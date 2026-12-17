package app.breez.audio

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Detector output, exactly the shared JSON contract (docs/team section 2). Times are ms from the
 * start of the analysed clip. Missing events are left out. Keep these types when the real
 * InhalerDetector.kt replaces the stub.
 */
@Serializable
data class DetectorEvent(
    val type: String, // actuation | inhale_start | inhale_end | next_breath
    @SerialName("t_ms") val tMs: Long,
    val conf: Float,
)

@Serializable
data class DetectorResult(
    val events: List<DetectorEvent>,
    @SerialName("noise_floor_db") val noiseFloorDb: Float,
    @SerialName("breath_heard") val breathHeard: Boolean,
) {
    /** Time of the first event of [type], or null if the detector did not report it. */
    fun t(type: String): Long? = events.firstOrNull { it.type == type }?.tMs
}
