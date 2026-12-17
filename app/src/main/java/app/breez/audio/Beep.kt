package app.breez.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** 1 kHz sync beep, played at the start of each Recorder-mode take for clap/beep alignment. */
object Beep {
    suspend fun play(ms: Int = 200, hz: Double = 1000.0, rate: Int = SAMPLE_RATE) {
        val n = rate * ms / 1000
        val ramp = rate / 200 // 5 ms fade in/out, avoids clicks
        val pcm = ShortArray(n) {
            val env = min(1.0, min(it, n - 1 - it).toDouble() / ramp)
            (sin(2 * PI * hz * it / rate) * env * 0.6 * Short.MAX_VALUE).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(n * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcm, 0, n)
            track.play()
            delay(ms + 100L)
        } finally {
            track.release()
        }
    }
}
