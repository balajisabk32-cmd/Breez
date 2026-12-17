package app.breez.perf

import android.content.Context

/**
 * STUB with the agreed signatures (docs/team/03-santhosh-data-pitch.md section 2b).
 * Santhosh replaces this file with the real CSV logger (due 18 Dec 21:00).
 */
object PerfLog {
    fun init(ctx: Context) {}

    @Suppress("UNUSED_PARAMETER")
    fun record(checkMs: Long, detectorMs: Long, cameraFps: Float) {}

    @Suppress("UNUSED_PARAMETER")
    fun lastRows(n: Int): List<Map<String, String>> = emptyList()
}
