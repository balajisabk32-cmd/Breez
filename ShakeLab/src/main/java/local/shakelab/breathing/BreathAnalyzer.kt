package local.shakelab.breathing

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Second-order IIR section (RBJ cookbook, transposed direct form II). */
internal class Biquad private constructor(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    /** Set the state to the steady state for a constant input, which avoids a start-up transient. */
    fun settle(x: Double) {
        val gain = (b0 + b1 + b2) / (1 + a1 + a2)
        val y = gain * x
        z1 = y - b0 * x
        z2 = b2 * x - a2 * y
    }

    companion object {
        private fun make(fc: Double, fs: Double, high: Boolean): Biquad {
            val w = 2 * PI * (fc / fs).coerceIn(1e-5, .49)
            val alpha = sin(w) / (2 * sqrt(.5))
            val c = cos(w)
            val a0 = 1 + alpha
            val b0 = (if (high) (1 + c) / 2 else (1 - c) / 2) / a0
            val b1 = (if (high) -(1 + c) else 1 - c) / a0
            return Biquad(b0, b1, b0, -2 * c / a0, (1 - alpha) / a0)
        }
        fun lowPass(fc: Double, fs: Double) = make(fc, fs, false)
        fun highPass(fc: Double, fs: Double) = make(fc, fs, true)
    }
}

/** What the per-frame chest measurement says about one frame. */
data class FrameQuality(
    val valid: Boolean,
    /** Per-frame noise of the mean displacement, mSW (spread of feature motion / sqrt(n)). */
    val noiseSigma: Float,
    val fps: Float,
)

/**
 * Turns the integrated chest displacement (mSW, up positive) into a waveform, breathing phases,
 * validated cycles and a rate. Pure Kotlin and independent of the camera, so a microphone
 * detector can be fused with its [BreathEvent] output later.
 */
class BreathAnalyzer(private val cfg: BreathingConfig = BreathingConfig()) {
    private val fs = cfg.sampleRateHz.toDouble()
    private val stepMs = 1000.0 / fs
    private val smoothAlpha = 1 - exp(-1 / (fs * cfg.smoothingSec.coerceAtLeast(.01f)))
    private val velocityAlpha = 1 - exp(-1 / (fs * .1))

    private val lowPass = Biquad.lowPass(cfg.bandHighHz.toDouble(), fs)
    private val highPass = Biquad.highPass(cfg.bandLowHz.toDouble(), fs)

    private val capacity = max(10, (cfg.waveformSeconds * cfg.sampleRateHz).toInt())
    private val wave = FloatArray(capacity) { Float.NaN }
    private var waveHead = 0

    private var nextGridMs = Double.NaN
    private var lastT = 0L
    private var lastY = 0.0
    private var lastValid = false
    private var lastGoodMs: Long? = null
    private var needSettle = true
    private var settledAt = 0L

    private var smooth = 0.0
    private var previousLow = 0.0
    private var velocity = 0.0
    private var noiseSigma = .3
    private var fps = 15.0

    // Extremum (Schmitt) detector on the band-passed waveform.
    private var direction = 0
    /** An extremum: time, band-passed value (for detection) and low-passed value (for amplitude). */
    private data class Ext(val t: Long, val band: Double, val low: Double)
    private var extreme = Ext(0, 0.0, 0.0)
    private var runMin = Ext(0, 0.0, 0.0)
    private var runMax = Ext(0, 0.0, 0.0)
    private var lastTrough: Ext? = null
    private var pendingPeak: Ext? = null

    /**
     * Approximate delay of the phase decision chain (smoothing + low-pass group delay + velocity
     * smoothing). Event timestamps are moved back by this amount.
     */
    val filterDelayMs = ((cfg.smoothingSec + sqrt(2.0) / (2 * PI * cfg.bandHighHz) + .1) * 1000).toLong()
    private val invalidTimes = ArrayDeque<Long>()
    private var lastResetMs = Long.MIN_VALUE

    // Velocity phase state machine.
    private var rawPhase = BreathPhase.ACQUIRING
    private var rawSince = 0L
    private var candidate = BreathPhase.ACQUIRING
    private var candidateSince = 0L
    private var noMovementReported = false

    val cycles = ArrayDeque<BreathCycle>()
    var breathCount = 0
        private set
    private val pending = mutableListOf<BreathEvent>()

    /** Optional diagnostics hook: why a candidate cycle was not counted. */
    var onReject: ((String) -> Unit)? = null

    var amplitudeThreshold = cfg.minAmplitude.toDouble()
        private set
    var velocityThreshold = cfg.minVelocity.toDouble()
        private set
    /** Noise amplitude the current tracking could produce on its own, mSW. */
    val noiseAmplitude get() = noiseSigma * sqrt(fps * 3.0)

    /** Restart filters and cycle tracking after a gap, artefact or re-acquisition. Counts stay. */
    fun reset(tMs: Long) {
        needSettle = true
        direction = 0
        lastTrough = null
        pendingPeak = null
        lastResetMs = tMs
        // Keep the session count, but learn rate and amplitude from fresh cycles.
        cycles.clear()
        invalidTimes.clear()
        lastGoodMs = null
        rawPhase = BreathPhase.ACQUIRING
        candidate = BreathPhase.ACQUIRING
        candidateSince = tMs
        rawSince = tMs
        noMovementReported = false
        nextGridMs = Double.NaN
    }

    fun clearAll() {
        reset(Long.MIN_VALUE)
        cycles.clear()
        breathCount = 0
        wave.fill(Float.NaN)
        pending.clear()
        invalidTimes.clear()
    }

    /** Add one frame: [y] is the integrated chest displacement at capture time [tMs]. */
    fun push(tMs: Long, y: Double, quality: FrameQuality) {
        // Noise is learned from every measured frame, including low-confidence ones, so a noisy
        // scene cannot lock itself out of ever being re-evaluated.
        if (quality.noiseSigma.isFinite())
            noiseSigma += (.05 * (quality.noiseSigma.coerceIn(.01f, 50f) - noiseSigma))
        if (quality.fps > 0) fps += .1 * (quality.fps.coerceIn(2f, 60f) - fps)
        // Frames can keep arriving while the chest is hidden.
        val referenceMs = lastGoodMs ?: lastT
        if (tMs < lastT || tMs - referenceMs > cfg.maxFrameGapMs) reset(tMs)
        if (quality.valid) lastGoodMs = tMs
        if (nextGridMs.isNaN()) {
            nextGridMs = tMs.toDouble()
            lastT = tMs
            lastY = y
            lastValid = quality.valid
        }
        while (nextGridMs <= tMs) {
            val span = (tMs - lastT).toDouble()
            val f = if (span <= 0) 1.0 else ((nextGridMs - lastT) / span).coerceIn(0.0, 1.0)
            sample(nextGridMs.toLong(), lastY + f * (y - lastY), quality.valid && lastValid)
            nextGridMs += stepMs
        }
        lastT = tMs
        lastY = y
        lastValid = quality.valid
    }

    private fun storeWave(v: Float) {
        wave[waveHead] = v
        waveHead = (waveHead + 1) % capacity
    }

    fun waveform(): FloatArray = FloatArray(capacity) { wave[(waveHead + it) % capacity] }

    fun drainEvents(): List<BreathEvent> = pending.toList().also { pending.clear() }

    private fun sample(t: Long, x: Double, valid: Boolean) {
        if (!valid) {
            if (!needSettle) invalidTimes.addLast(t)
            storeWave(Float.NaN)
            return
        }
        if (needSettle) {
            smooth = x
            lowPass.settle(x)
            highPass.settle(x)
            previousLow = x
            velocity = 0.0
            needSettle = false
            settledAt = t
            runMin = Ext(t, 0.0, x); runMax = runMin
        }
        smooth += smoothAlpha * (x - smooth)
        val low = lowPass.process(smooth)
        val band = highPass.process(low)
        velocity += velocityAlpha * ((low - previousLow) * fs - velocity)
        previousLow = low
        storeWave(band.toFloat())
        while (invalidTimes.isNotEmpty() && t - invalidTimes.first() > cfg.maxPeriodMs) invalidTimes.removeFirst()

        updateThresholds(t)
        if (t - settledAt < cfg.warmupMs / 2) return  // let the filters settle before detecting extrema
        extrema(Ext(t, band, low))
        phase(t)
    }

    private fun recentAmplitude(t: Long): Double? {
        val recent = cycles.filter { t - it.endMs < 40_000 }.takeLast(5)
        if (recent.isEmpty()) return null
        return recent.map { (it.inhaleAmplitude + it.exhaleAmplitude) / 2.0 }.sorted()[recent.size / 2]
    }

    private fun updateThresholds(t: Long) {
        val recent = recentAmplitude(t)
        val noiseVelocity = noiseSigma * sqrt(2 * fps * cfg.bandHighHz)
        amplitudeThreshold = maxOf(cfg.minAmplitude.toDouble(), cfg.noiseAmplitudeFactor * noiseAmplitude,
            cfg.relativeAmplitudeFactor * (recent ?: 0.0))
        // A sinusoid of amplitude A (peak-to-peak) and period P peaks at pi*A/P per second.
        val recentPeriod = cycles.takeLast(5).map { it.periodMs }.sorted().getOrNull(cycles.takeLast(5).size / 2)
        val relativeVelocity = if (recent != null && recentPeriod != null)
            cfg.relativeVelocityFactor * PI * recent / (recentPeriod / 1000.0) else 0.0
        velocityThreshold = maxOf(cfg.minVelocity.toDouble(), cfg.noiseVelocityFactor * noiseVelocity, relativeVelocity)
    }

    private fun extrema(e: Ext) {
        val delta = amplitudeThreshold
        val v = e.band
        when (direction) {
            0 -> {
                if (v < runMin.band) runMin = e
                if (v > runMax.band) runMax = e
                if (v - runMin.band >= delta) {
                    direction = 1; extreme = e
                    lastTrough = runMin
                } else if (runMax.band - v >= delta) {
                    direction = -1; extreme = e
                }
            }
            1 -> if (v > extreme.band) extreme = e else if (extreme.band - v >= delta) {
                val held = pendingPeak
                // After an ignored trough, keep the earlier peak (start of a hold) unless the chest
                // clearly rose further.
                if (lastTrough != null) pendingPeak = if (held != null && extreme.low - held.low < .5 * delta) held else extreme
                direction = -1; extreme = e
            }
            else -> if (v < extreme.band) extreme = e else if (v - extreme.band >= delta) {
                val trough = extreme
                val start = lastTrough
                val peak = pendingPeak
                val spurious = start != null && peak != null && peak.t > start.t && !validate(start, peak, trough)
                    && peak.low - trough.low < .5 * delta && trough.t - start.t < cfg.maxPeriodMs
                if (spurious) {
                    // The band-passed signal turned (filter decay during a hold) but the chest did
                    // not come down. Keep the original start and peak and wait for a real trough.
                    onReject?.invoke("trough at ${trough.t} ignored: no real descent")
                } else {
                    lastTrough = trough
                    pendingPeak = null
                }
                direction = 1; extreme = e
            }
        }
    }

    /** Counts the cycle if it passes every check. Returns whether it was counted. */
    private fun validate(start: Ext, peak: Ext, end: Ext): Boolean {
        val inhaleMs = peak.t - start.t
        val exhaleMs = end.t - peak.t
        val period = end.t - start.t
        // Amplitude comes from the low-passed displacement, not the band-passed one: the high-pass
        // stage undershoots after deep breaths and decays during holds, which would create or
        // hide cycles. Measuring the peak above the straight line joining the two troughs cancels
        // slow linear drift (posture, slouching) and rejects rises that never come back down.
        val baseline = start.low + (end.low - start.low) * (peak.t - start.t) / period.coerceAtLeast(1)
        val amplitude = peak.low - baseline
        val inhaleAmp = peak.low - start.low
        val exhaleAmp = peak.low - end.low
        val invalid = invalidTimes.count { it in start.t..end.t }
        val why = when {
            inhaleMs !in cfg.minInhaleMs..cfg.maxInhaleMs -> "inhale $inhaleMs ms"
            exhaleMs !in cfg.minExhaleMs..cfg.maxExhaleMs -> "exhale $exhaleMs ms"
            period !in cfg.minPeriodMs..cfg.maxPeriodMs -> "period $period ms"
            amplitude < amplitudeThreshold * .8 -> "amplitude %.2f < %.2f".format(amplitude, amplitudeThreshold * .8)
            inhaleAmp <= 0 || exhaleAmp <= 0 -> "peak below a trough"
            start.t <= lastResetMs -> "spans a reset"
            invalid > cfg.maxInvalidFractionInCycle * period / stepMs -> "$invalid invalid samples"
            else -> null
        }
        if (why != null) {
            onReject?.invoke("cycle ${start.t}-${end.t} rejected: $why")
            return false
        }
        val cycle = BreathCycle(start.t, peak.t, end.t, inhaleAmp.toFloat(), exhaleAmp.toFloat())
        cycles.addLast(cycle)
        while (cycles.size > 64) cycles.removeFirst()
        breathCount++
        pending += BreathEvent(BreathEventType.CYCLE, end.t, start.t, end.t, amplitude.toFloat())
        return true
    }

    private fun phase(t: Long) {
        val on = velocityThreshold
        val next = when {
            velocity > on -> BreathPhase.INHALATION
            velocity < -on -> BreathPhase.EXHALATION
            abs(velocity) < on * .5 -> BreathPhase.PAUSE
            rawPhase == BreathPhase.ACQUIRING -> BreathPhase.PAUSE
            else -> rawPhase
        }
        if (next != candidate) {
            candidate = next
            candidateSince = t
        }
        if (candidate != rawPhase && t - candidateSince >= cfg.minPhaseMs) {
            rawPhase = candidate
            rawSince = candidateSince
            noMovementReported = false
            val onset = rawSince - filterDelayMs
            pending += when (rawPhase) {
                BreathPhase.INHALATION -> BreathEvent(BreathEventType.INHALE_ONSET, onset)
                BreathPhase.EXHALATION -> BreathEvent(BreathEventType.EXHALE_ONSET, onset)
                else -> BreathEvent(BreathEventType.MOVEMENT_STOPPED, onset)
            }
        }
        if (rawPhase == BreathPhase.PAUSE && !noMovementReported && t - rawSince >= cfg.noMovementMs) {
            noMovementReported = true
            pending += BreathEvent(BreathEventType.NO_MOVEMENT, t, rawSince, t)
        }
    }

    /** Phase at time [t] from the velocity state machine, before image-quality gating. */
    fun phaseAt(t: Long): BreathPhase = when {
        needSettle || t - settledAt < cfg.warmupMs -> BreathPhase.ACQUIRING
        rawPhase == BreathPhase.PAUSE && t - rawSince >= cfg.noMovementMs -> BreathPhase.NO_MOVEMENT
        else -> rawPhase
    }

    /** Median trough-to-trough period of validated cycles ending inside the rolling window. */
    fun rate(t: Long): Pair<Float?, Int> {
        val window = cycles.filter { t - it.endMs <= cfg.rateWindowMs }
        if (window.size < cfg.minCyclesForRate) return null to window.size
        val periods = window.map { it.periodMs }.sorted()
        val median = if (periods.size % 2 == 1) periods[periods.size / 2].toDouble()
        else (periods[periods.size / 2 - 1] + periods[periods.size / 2]) / 2.0
        return (60_000.0 / median).toFloat() to window.size
    }

    fun recentAmplitudeOrNull(t: Long) = recentAmplitude(t)
}
