package app.breez.score

import app.breez.audio.DetectorResult
import kotlinx.serialization.Serializable
import kotlin.math.abs

enum class StepStatus { OK, BAD, UNKNOWN }

/**
 * One scored step. [value] is the measured number: ms for steps 1-3, and for step 4 the fraction of
 * the way from the user's neutral pitch to their chin-up pitch (1.0 = full chin-up). [code] is the
 * fix id when the step is BAD.
 */
@Serializable
data class StepResult(val step: Int, val status: StepStatus, val value: Float? = null, val code: String? = null)

@Serializable
data class Calibration(val neutralPitch: Float, val chinUpPitch: Float, val noiseFloorDb: Float)

/** [fix] is one of the FixSpeaker ids, or null when nothing failed but some steps could not be measured. */
@Serializable
data class Score(val steps: List<StepResult>, val fix: String?) {
    val stepsOk: Int get() = steps.count { it.status == StepStatus.OK }
}

/**
 * The four checks of docs/team/02-balaji-android.md section 4. Every threshold here is a Breez
 * design choice, not a clinical limit; the UI and README say so.
 */
object Rules {
    const val PRESS_EARLIEST_MS = -200L // actuation - inhale_start
    const val PRESS_LATEST_MS = 500L
    const val MIN_INHALE_MS = 3000L
    const val MIN_HOLD_MS = 5000L
    const val CHIN_MIN_FRACTION = 0.4f
    /** A calibration whose chin-up differs from neutral by less than this cannot be scored. */
    const val MIN_CALIBRATION_SPAN_DEG = 3f

    /** Fix priority (CRITIKAL study: pressing out of time and chin not raised were the critical errors). */
    private val PRIORITY = listOf(1, 4, 3, 2)

    fun score(det: DetectorResult, pitchAtPress: Float?, cal: Calibration?): Score {
        val press = det.t("actuation") ?: return stopped("no_press")
        if (!det.breathHeard) return stopped("no_breath")
        val start = det.t("inhale_start")
        val end = det.t("inhale_end")
        val next = det.t("next_breath")

        val steps = listOf(
            coordination(start?.let { press - it }),
            inhale(if (start != null && end != null) end - start else null),
            hold(if (end != null && next != null) next - end else null),
            chinUp(pitchAtPress, cal),
        )
        val fix = PRIORITY.map { steps[it - 1] }.firstOrNull { it.status == StepStatus.BAD }?.code
            ?: if (steps.all { it.status == StepStatus.OK }) "all_ok" else null
        return Score(steps, fix)
    }

    fun coordination(diffMs: Long?): StepResult = when {
        diffMs == null -> StepResult(1, StepStatus.UNKNOWN)
        diffMs < PRESS_EARLIEST_MS -> StepResult(1, StepStatus.BAD, diffMs.toFloat(), "early")
        diffMs > PRESS_LATEST_MS -> StepResult(1, StepStatus.BAD, diffMs.toFloat(), "late")
        else -> StepResult(1, StepStatus.OK, diffMs.toFloat())
    }

    fun inhale(ms: Long?): StepResult = when {
        ms == null -> StepResult(2, StepStatus.UNKNOWN)
        ms >= MIN_INHALE_MS -> StepResult(2, StepStatus.OK, ms.toFloat())
        else -> StepResult(2, StepStatus.BAD, ms.toFloat(), "short")
    }

    fun hold(ms: Long?): StepResult = when {
        ms == null -> StepResult(3, StepStatus.UNKNOWN)
        ms >= MIN_HOLD_MS -> StepResult(3, StepStatus.OK, ms.toFloat())
        else -> StepResult(3, StepStatus.BAD, ms.toFloat(), "nohold")
    }

    /**
     * OK if the pitch at the press is closer to the user's chin-up than to their neutral pitch, and at
     * least 40% of the way from neutral to chin-up. Relative scoring makes the matrix sign irrelevant.
     */
    fun chinUp(pitch: Float?, cal: Calibration?): StepResult {
        if (pitch == null || cal == null) return StepResult(4, StepStatus.UNKNOWN)
        val span = cal.chinUpPitch - cal.neutralPitch
        if (abs(span) < MIN_CALIBRATION_SPAN_DEG) return StepResult(4, StepStatus.UNKNOWN)
        val fraction = (pitch - cal.neutralPitch) / span
        val closerToChinUp = abs(pitch - cal.chinUpPitch) < abs(pitch - cal.neutralPitch)
        return if (closerToChinUp && fraction >= CHIN_MIN_FRACTION) StepResult(4, StepStatus.OK, fraction)
        else StepResult(4, StepStatus.BAD, fraction, "headdown")
    }

    private fun stopped(fix: String) = Score((1..4).map { StepResult(it, StepStatus.UNKNOWN) }, fix)
}
