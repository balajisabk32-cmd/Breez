package local.shakelab.breathing

import org.opencv.core.Mat
import kotlin.math.max

/**
 * Frame-based camera breathing detector. Feed it every analysed frame of the existing camera
 * stream; it never opens a camera itself.
 *
 * ```
 * val detector = BreathingDetector()
 * val obs = detector.update(gray, captureMs, latestPose, handAndInhalerBoxes)
 * ```
 *
 * Missing chest movement is reported as [BreathPhase.NO_MOVEMENT] ("no detectable movement"),
 * never as a confirmed breath-hold. Bad lighting, motion, occlusion or missing landmarks give
 * [BreathPhase.UNCERTAIN] or [BreathPhase.ACQUIRING] with a reason.
 */
class BreathingDetector(val cfg: BreathingConfig = BreathingConfig()) : AutoCloseable {
    private val tracker = ChestTracker(cfg)
    private val analyzer = BreathAnalyzer(cfg)
    private var cumulative = 0.0
    private var artifactUntil = Long.MIN_VALUE
    private var restartAfterArtifact = false
    private var lastT = Long.MIN_VALUE
    private var fps = 0f
    private var everTracked = false
    private var lastPhase = BreathPhase.ACQUIRING

    /** Optional diagnostics (rejected cycles). */
    var onDebug: ((String) -> Unit)?
        get() = analyzer.onReject
        set(value) { analyzer.onReject = value }

    fun reset() {
        tracker.reset()
        analyzer.clearAll()
        cumulative = 0.0
        artifactUntil = Long.MIN_VALUE
        restartAfterArtifact = false
        lastT = Long.MIN_VALUE
        fps = 0f
        everTracked = false
        lastPhase = BreathPhase.ACQUIRING
    }

    fun update(gray: Mat, tMs: Long, pose: PoseInput?, exclusions: List<Roi> = emptyList()): BreathingObservation {
        val started = System.nanoTime()
        if (lastT != Long.MIN_VALUE && tMs > lastT) {
            val instant = 1000f / (tMs - lastT)
            fps = if (fps == 0f) instant else .9f * fps + .1f * instant
        }
        lastT = tMs
        val frame = tracker.update(gray, tMs, pose, exclusions)
        val events = mutableListOf<BreathEvent>()
        if (frame.reacquired) {
            analyzer.reset(tMs)
            events += BreathEvent(BreathEventType.REACQUIRED, tMs)
        }
        if (frame.roi != null) everTracked = true

        val motion = when {
            frame.roi == null -> null
            frame.cameraSpeed > cfg.maxCameraSpeed -> "Camera moving"
            frame.bodySpeedY > cfg.maxBodySpeedVertical || frame.bodySpeedX > cfg.maxBodySpeedHorizontal -> "Body moving"
            frame.measured && frame.rejected > cfg.maxRejectedFraction -> "Movement over the chest"
            else -> null
        }
        if (motion != null) {
            artifactUntil = tMs + cfg.artifactHoldMs
            restartAfterArtifact = true
        }
        val reason = when {
            frame.roi == null -> if (everTracked) "Reacquiring chest: keep both shoulders in view" else "Finding chest: show both shoulders"
            frame.luma < cfg.minLuma -> "Too dark"
            frame.luma > cfg.maxLuma -> "Overexposed"
            frame.contrast < cfg.minContrast -> "Poor lighting or low contrast"
            frame.occluded > cfg.maxOccludedFraction -> "Chest occluded"
            motion != null -> motion
            tMs < artifactUntil -> "Settling after movement"
            !frame.measured -> "Too few trackable chest features"
            else -> null
        }
        if (reason == null && restartAfterArtifact) {
            analyzer.reset(tMs)
            restartAfterArtifact = false
        }
        val confidence = if (frame.roi == null) 0f else confidence(frame, tMs)
        // The waveform keeps integrating through low-quality frames, but those samples are marked
        // invalid so no cycle can be validated from them.
        if (reason == null) cumulative += frame.dy
        val valid = reason == null && confidence >= cfg.uncertainBelow
        analyzer.push(tMs, cumulative, FrameQuality(valid, frame.noiseSigma, fps))
        events += analyzer.drainEvents()
        var why = reason ?: ""
        var phase = when {
            frame.roi == null -> BreathPhase.ACQUIRING
            reason != null -> BreathPhase.UNCERTAIN
            confidence < cfg.uncertainBelow -> BreathPhase.UNCERTAIN.also { why = "Low signal quality" }
            else -> analyzer.phaseAt(tMs)
        }
        if (phase == BreathPhase.NO_MOVEMENT) {
            // Only claim "no detectable movement" when a small breath would have been visible.
            if (cfg.noiseAmplitudeFactor * analyzer.noiseAmplitude > 2 * cfg.minAmplitude || confidence < .5f) {
                phase = BreathPhase.UNCERTAIN
                why = "Movement below detection limit"
            } else if (frame.points < cfg.goodChestPoints * 3 / 4) {
                phase = BreathPhase.UNCERTAIN
                why = "Too little chest texture to confirm stillness"
            } else why = "No chest movement detected (not a confirmed breath-hold)"
        }
        if (phase == BreathPhase.ACQUIRING && why.isEmpty()) why = "Measuring signal"
        if (phase == BreathPhase.UNCERTAIN && lastPhase != BreathPhase.UNCERTAIN) events += BreathEvent(BreathEventType.UNCERTAIN, tMs)
        lastPhase = phase
        val (rate, cycles) = analyzer.rate(tMs)
        return BreathingObservation(
            tMs = tMs, phase = phase, reason = why, breathCount = analyzer.breathCount,
            breathsPerMinute = rate, cyclesInWindow = cycles, confidence = confidence, roi = frame.roi,
            frameWidth = gray.cols(), frameHeight = gray.rows(), waveform = analyzer.waveform(),
            sampleRateHz = cfg.sampleRateHz, trackedPoints = frame.points,
            amplitudeThreshold = analyzer.amplitudeThreshold.toFloat(), noiseAmplitude = analyzer.noiseAmplitude.toFloat(), backgroundPoints = frame.backgroundPoints,
            processingMs = (System.nanoTime() - started) / 1e6f, events = events,
        )
    }

    private fun ramp(v: Float, lo: Float, hi: Float) = ((v - lo) / max(1e-6f, hi - lo)).coerceIn(0f, 1f)

    /** Heuristic quality index: product of tracking, lighting, occlusion, motion, pose and SNR terms. */
    private fun confidence(f: ChestFrame, t: Long): Float {
        val track = ramp(f.points.toFloat(), cfg.minChestPoints.toFloat(), cfg.goodChestPoints.toFloat())
        val light = minOf(ramp(f.luma, cfg.minLuma, cfg.minLuma + 25), ramp(255 - f.luma, 255 - cfg.maxLuma, 270 - cfg.maxLuma),
            ramp(f.contrast, cfg.minContrast, cfg.minContrast * 2.5f))
        val occlusion = 1 - (f.occluded / cfg.maxOccludedFraction).coerceIn(0f, 1f).let { it * it }
        val m = maxOf(f.cameraSpeed / cfg.maxCameraSpeed, f.bodySpeedY / cfg.maxBodySpeedVertical,
            f.bodySpeedX / cfg.maxBodySpeedHorizontal, f.rejected / cfg.maxRejectedFraction).coerceIn(0f, 1f)
        val motion = 1 - m * m
        val age = if (f.poseAgeMs == Long.MAX_VALUE) 1f else (f.poseAgeMs.toFloat() / cfg.holdWithoutPoseMs).coerceIn(0f, 1f)
        val pose = ramp(f.poseVisibility, .4f, .8f) * (1 - .5f * age)
        val camera = if (f.cameraCompensated) 1f else .8f
        val expected = analyzer.recentAmplitudeOrNull(t)?.toFloat() ?: (2 * cfg.minAmplitude)
        val noise = (cfg.noiseAmplitudeFactor * analyzer.noiseAmplitude).toFloat().coerceAtLeast(1e-3f)
        val snr = ramp(expected / noise, .7f, 2.5f)
        val settle = if (t < artifactUntil) .3f else 1f
        return (track * light * occlusion * motion * pose * camera * snr * settle).coerceIn(0f, 1f)
    }

    override fun close() = tracker.close()
}
