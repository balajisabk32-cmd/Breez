package local.shakelab.breathing

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Camera breathing module. Everything in this package except [PoseSource] is free of Android
 * types, so the same code runs in JVM unit tests with desktop OpenCV.
 *
 * Units: motion is expressed in thousandths of the shoulder width ("mSW"), so thresholds do not
 * depend on the camera distance or resolution. Positive waveform values mean the chest moved up
 * in the image, which is the expected direction for an inhalation in a frontal view.
 */
data class BreathingConfig(
    /** Longest side of the grey frame handed to the detector. */
    val analysisMaxSide: Int = 480,
    /** Pose inference runs at most this often. Optical flow carries the ROI in between. */
    val poseIntervalMs: Long = 200,
    val poseFreshMs: Long = 800,
    val minShoulderVisibility: Float = .5f,

    // Chest ROI geometry, relative to shoulder width (SW) and torso length.
    val roiAboveShoulders: Float = .08f,
    val roiBelowShoulders: Float = .55f,
    val roiSideMargin: Float = 0f,
    /** Re-anchor the ROI only when the smoothed pose moves this far (landmark jitter deadband). */
    val roiReanchorShift: Float = .12f,
    /** A larger jump means the person moved: restart the filters (counts are kept). */
    val roiResetShift: Float = .5f,
    /** Keep following the chest by optical flow for this long after the pose disappears. */
    val holdWithoutPoseMs: Long = 2000,

    // Feature tracking.
    val maxChestPoints: Int = 80,
    val minChestPoints: Int = 12,
    val goodChestPoints: Int = 40,
    val maxBackgroundPoints: Int = 50,
    val minBackgroundInliers: Int = 8,
    val lkWindow: Int = 15,
    val lkLevels: Int = 2,
    val forwardBackwardMaxPx: Float = .6f,
    val reseedMs: Long = 3000,
    /** Hand / inhaler boxes are grown by this fraction because hand results can be ~300 ms old. */
    val exclusionInflate: Float = .3f,
    val maxOccludedFraction: Float = .45f,
    val maxRejectedFraction: Float = .5f,

    // Image quality.
    val minLuma: Float = 35f,
    val maxLuma: Float = 235f,
    val minContrast: Float = 6f,

    // Motion artefacts, in mSW per second.
    val maxCameraSpeed: Float = 180f,
    val maxBodySpeedVertical: Float = 140f,
    val maxBodySpeedHorizontal: Float = 70f,
    val artifactHoldMs: Long = 1500,
    val maxFrameGapMs: Long = 800,

    // Signal chain.
    val sampleRateHz: Float = 10f,
    val smoothingSec: Float = .1f,
    val bandLowHz: Float = .05f,
    val bandHighHz: Float = 1.0f,

    // Adaptive thresholds.
    val minAmplitude: Float = 2.0f,
    val noiseAmplitudeFactor: Float = 4f,
    val relativeAmplitudeFactor: Float = .3f,
    val minVelocity: Float = 1.6f,
    val noiseVelocityFactor: Float = 4f,
    val relativeVelocityFactor: Float = .15f,

    // Temporal state machine.
    val minPhaseMs: Long = 200,
    val noMovementMs: Long = 5000,
    val warmupMs: Long = 3000,

    // Cycle validation.
    val minInhaleMs: Long = 500,
    val maxInhaleMs: Long = 12000,
    val minExhaleMs: Long = 500,
    val maxExhaleMs: Long = 25000,
    val minPeriodMs: Long = 1500,
    val maxPeriodMs: Long = 30000,
    val maxInvalidFractionInCycle: Float = .2f,

    // Rate.
    val rateWindowMs: Long = 30000,
    val minCyclesForRate: Int = 2,

    /** Below this signal quality the module answers "Uncertain". */
    val uncertainBelow: Float = .35f,
    val waveformSeconds: Int = 30,
)

data class Roi(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val cx get() = (left + right) / 2
    val cy get() = (top + bottom) / 2
    val area get() = max(0f, width) * max(0f, height)
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun translate(dx: Float, dy: Float) = Roi(left + dx, top + dy, right + dx, bottom + dy)
    fun inflate(fraction: Float): Roi {
        val gx = width * fraction / 2
        val gy = height * fraction / 2
        return Roi(left - gx, top - gy, right + gx, bottom + gy)
    }
    fun clip(w: Int, h: Int) = Roi(left.coerceIn(0f, w - 1f), top.coerceIn(0f, h - 1f),
        right.coerceIn(0f, w - 1f), bottom.coerceIn(0f, h - 1f))
    fun intersects(o: Roi) = min(right, o.right) > max(left, o.left) && min(bottom, o.bottom) > max(top, o.top)
    fun centerDistance(o: Roi) = hypot(cx - o.cx, cy - o.cy)
}

data class PoseLandmark(val x: Float, val y: Float, val visibility: Float)

/**
 * One pose result in detector pixel coordinates. [landmarks] uses MediaPipe's 33-point order and
 * is empty when the model found nobody. [tMs] is the capture time of the frame the pose came from.
 */
data class PoseInput(val tMs: Long, val landmarks: List<PoseLandmark>, val mask: PersonMask? = null) {
    fun point(index: Int) = landmarks.getOrNull(index)

    companion object {
        const val NOSE = 0
        const val LEFT_SHOULDER = 11
        const val RIGHT_SHOULDER = 12
        const val LEFT_HIP = 23
        const val RIGHT_HIP = 24
        /** Nose, eyes, ears and mouth. */
        val FACE = 0..10
    }
}

/**
 * Person segmentation (0–1 per cell) covering the whole detector frame at a lower resolution.
 * Used so chest features are seeded on the person and not on background visible inside the ROI.
 */
class PersonMask(val width: Int, val height: Int, val values: FloatArray) {
    init { require(values.size == width * height) }

    /** Binary mask shrunk by [radius] cells, so LK windows do not straddle the silhouette. */
    fun eroded(radius: Int, threshold: Float = .5f): BooleanArray {
        val inside = BooleanArray(values.size) { values[it] >= threshold }
        if (radius <= 0) return inside
        val rows = BooleanArray(values.size)
        for (y in 0 until height) {
            var run = 0
            val left = IntArray(width)
            for (x in 0 until width) { run = if (inside[y * width + x]) run + 1 else 0; left[x] = run }
            run = 0
            for (x in width - 1 downTo 0) {
                run = if (inside[y * width + x]) run + 1 else 0
                rows[y * width + x] = left[x] > radius && run > radius
            }
        }
        val out = BooleanArray(values.size)
        for (x in 0 until width) {
            var run = 0
            val up = IntArray(height)
            for (y in 0 until height) { run = if (rows[y * width + x]) run + 1 else 0; up[y] = run }
            run = 0
            for (y in height - 1 downTo 0) {
                run = if (rows[y * width + x]) run + 1 else 0
                out[y * width + x] = up[y] > radius && run > radius
            }
        }
        return out
    }
}

enum class BreathPhase(val label: String) {
    ACQUIRING("Acquiring"),
    INHALATION("Inhalation"),
    EXHALATION("Exhalation"),
    PAUSE("Pause"),
    /** Never reported as a breath-hold: the camera only sees that nothing moved. */
    NO_MOVEMENT("No detectable movement"),
    UNCERTAIN("Uncertain"),
}

enum class BreathEventType { INHALE_ONSET, EXHALE_ONSET, MOVEMENT_STOPPED, NO_MOVEMENT, CYCLE, UNCERTAIN, REACQUIRED }

/** Timestamped event for later fusion with the microphone detector. Times are capture times. */
data class BreathEvent(val type: BreathEventType, val tMs: Long, val startMs: Long = tMs,
                       val endMs: Long = tMs, val amplitude: Float = 0f)

data class BreathCycle(val startMs: Long, val peakMs: Long, val endMs: Long,
                       val inhaleAmplitude: Float, val exhaleAmplitude: Float) {
    val periodMs get() = endMs - startMs
}

data class BreathingObservation(
    val tMs: Long,
    val phase: BreathPhase,
    val reason: String,
    val breathCount: Int,
    /** Null until enough validated cycles exist inside the rolling window. */
    val breathsPerMinute: Float?,
    val cyclesInWindow: Int,
    /** Heuristic 0–1 tracking/signal quality index. Not a calibrated probability. */
    val confidence: Float,
    val roi: Roi?,
    val frameWidth: Int,
    val frameHeight: Int,
    /** Band-passed waveform, oldest first, at [sampleRateHz]. NaN where the signal was invalid. */
    val waveform: FloatArray,
    val sampleRateHz: Float,
    val trackedPoints: Int,
    /** Current adaptive cycle amplitude threshold and tracking noise amplitude, mSW. */
    val amplitudeThreshold: Float,
    val noiseAmplitude: Float,
    val backgroundPoints: Int,
    val processingMs: Float,
    val events: List<BreathEvent>,
) {
    val certain get() = phase != BreathPhase.UNCERTAIN && phase != BreathPhase.ACQUIRING
}
