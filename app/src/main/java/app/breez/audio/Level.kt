package app.breez.audio

import kotlin.math.log10
import kotlin.math.sqrt

object Level {
    /** RMS level in dBFS (0 = full scale). Silence returns -96. */
    fun dbfs(pcm: ShortArray, from: Int = 0, to: Int = pcm.size): Float {
        if (to <= from) return -96f
        var sum = 0.0
        for (i in from until to) { val s = pcm[i].toDouble(); sum += s * s }
        val rms = sqrt(sum / (to - from)) / 32768.0
        return if (rms <= 1.6e-5) -96f else (20 * log10(rms)).toFloat()
    }

    /** dBFS mapped to 0..1 for meters: -60 dB and below is empty, 0 dB is full. */
    fun meter(db: Float): Float = ((db + 60f) / 60f).coerceIn(0f, 1f)
}
