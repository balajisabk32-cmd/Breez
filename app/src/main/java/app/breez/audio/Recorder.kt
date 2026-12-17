package app.breez.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Mono 16 kHz PCM16 microphone capture. VOICE_RECOGNITION is used because most phones apply no
 * AGC or noise suppression to it; training data and live checks both come through here, so they match.
 */
class Recorder(private val sampleRate: Int = SAMPLE_RATE) {
    @Volatile private var running = false

    /** elapsedRealtime (ms) of the first recorded sample, for aligning audio with camera frames. */
    @Volatile var firstSampleElapsedMs: Long = 0L
        private set

    fun stop() { running = false }

    /**
     * Records until [stop] or [maxMs]. [onBlock] gets (samples so far, dBFS of the last ~50 ms block)
     * on the recording thread. Caller must hold RECORD_AUDIO.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(maxMs: Int, onBlock: (Int, Float) -> Unit = { _, _ -> }): ShortArray =
        withContext(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, sampleRate / 2), // >= 250 ms of buffer
            )
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone is busy or unavailable" }
            val out = ShortArray((sampleRate.toLong() * maxMs / 1000).toInt())
            val block = ShortArray(sampleRate / 20)
            var n = 0
            running = true
            try {
                rec.startRecording()
                while (running && isActive && n < out.size) {
                    val r = rec.read(block, 0, minOf(block.size, out.size - n))
                    if (r < 0) error("Microphone read failed ($r)")
                    if (r == 0) continue
                    if (n == 0) firstSampleElapsedMs = SystemClock.elapsedRealtime() - r * 1000L / sampleRate
                    System.arraycopy(block, 0, out, n, r)
                    n += r
                    onBlock(n, Level.dbfs(block, 0, r))
                }
            } finally {
                running = false
                runCatching { rec.stop() }
                rec.release()
            }
            out.copyOf(n)
        }
}
