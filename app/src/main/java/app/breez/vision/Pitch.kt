package app.breez.vision

import kotlin.math.abs
import kotlin.math.atan2

/** One camera result: when (elapsedRealtime ms) and head pitch in degrees, or null if no face. */
data class PitchSample(val tMs: Long, val pitchDeg: Float?)

object Pitch {
    /**
     * Head pitch (rotation about the x axis) from MediaPipe's 4x4 facial transformation matrix,
     * read as column-major: element(row, col) = m[col * 4 + row]. The sign and zero point are not
     * trusted (a transposed or mirrored matrix only flips the sign); scoring is always relative
     * to the user's own calibration. Result is folded into (-90, 90].
     */
    fun fromMatrix(m: FloatArray): Float {
        require(m.size == 16) { "Expected a 4x4 matrix" }
        var deg = Math.toDegrees(atan2(m[6].toDouble(), m[10].toDouble())).toFloat()
        if (deg > 90f) deg -= 180f
        if (deg <= -90f) deg += 180f
        return deg
    }

    /** Pitch of the sample nearest [tMs] that saw a face, if one is within [maxGapMs]. */
    fun nearest(samples: List<PitchSample>, tMs: Long, maxGapMs: Long = 300): Float? =
        samples.filter { it.pitchDeg != null && abs(it.tMs - tMs) <= maxGapMs }
            .minByOrNull { abs(it.tMs - tMs) }?.pitchDeg

    /** Mean pitch of samples that saw a face, or null if fewer than [minFaceFraction] of them did. */
    fun mean(samples: List<PitchSample>, minFaceFraction: Float = 0.5f): Float? {
        val seen = samples.mapNotNull { it.pitchDeg }
        if (samples.isEmpty() || seen.size < samples.size * minFaceFraction) return null
        return seen.average().toFloat()
    }

    fun faceFraction(samples: List<PitchSample>): Float =
        if (samples.isEmpty()) 0f else samples.count { it.pitchDeg != null }.toFloat() / samples.size
}
