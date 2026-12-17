package app.breez.check

import android.content.Context
import app.breez.audio.DetectorResult
import app.breez.score.Score
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One finished check. No audio or video is kept: only these numbers. */
@Serializable
data class CheckRecord(
    val timestamp: Long,
    val detector: DetectorResult,
    val pitchAtPress: Float?,
    val faceSeenFraction: Float,
    val score: Score,
    val checkMs: Long,
    val detectorMs: Long,
    val cameraFps: Float,
    val detectorStub: Boolean,
)

/** Checks are saved as filesDir/checks/{timestamp}.json. */
object CheckStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private fun dir(ctx: Context) = File(ctx.filesDir, "checks").apply { mkdirs() }

    fun save(ctx: Context, rec: CheckRecord) {
        File(dir(ctx), "${rec.timestamp}.json").writeText(json.encodeToString(CheckRecord.serializer(), rec))
    }

    /** Newest first. Files that no longer parse are skipped. */
    fun list(ctx: Context): List<CheckRecord> =
        dir(ctx).listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString(CheckRecord.serializer(), it.readText()) }.getOrNull() }
            .sortedByDescending { it.timestamp }
}
