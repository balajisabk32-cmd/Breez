package app.breez.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Shared audio format (docs/team section 2): WAV, 16 kHz, mono, 16-bit PCM. */
const val SAMPLE_RATE = 16000

object WavWriter {
    fun toBytes(pcm: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataBytes = pcm.size * 2
        val b = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + dataBytes)
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
        b.putShort(1) // PCM
        b.putShort(1) // mono
        b.putInt(sampleRate).putInt(sampleRate * 2)
        b.putShort(2) // block align
        b.putShort(16) // bits per sample
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes)
        for (s in pcm) b.putShort(s)
        return b.array()
    }

    fun write(file: File, pcm: ShortArray, sampleRate: Int = SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        file.writeBytes(toBytes(pcm, sampleRate))
    }
}

class WavData(val pcm: ShortArray, val sampleRate: Int)

object WavReader {
    /** Reads a 16-bit PCM WAV (first channel if stereo). Skips extra chunks such as LIST. */
    fun read(bytes: ByteArray): WavData {
        require(bytes.size >= 12 && ascii(bytes, 0) == "RIFF" && ascii(bytes, 8) == "WAVE") { "Not a WAV file" }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 0
        var channels = 0
        while (pos + 8 <= bytes.size) {
            val id = ascii(bytes, pos)
            val size = b.getInt(pos + 4)
            val body = pos + 8
            val avail = bytes.size - body
            val len = if (size < 0 || size > avail) avail else size
            when (id) {
                "fmt " -> {
                    val format = b.getShort(body).toInt()
                    channels = b.getShort(body + 2).toInt()
                    rate = b.getInt(body + 4)
                    val bits = b.getShort(body + 14).toInt()
                    require((format == 1 || format == -2) && bits == 16) { "Need 16-bit PCM WAV (got format $format, $bits bit)" }
                }
                "data" -> {
                    require(rate > 0 && channels > 0) { "WAV has no fmt chunk before data" }
                    val frame = 2 * channels
                    return WavData(ShortArray(len / frame) { b.getShort(body + it * frame) }, rate)
                }
            }
            pos = body + len + (len and 1)
        }
        error("WAV has no data chunk")
    }

    fun read(file: File): WavData = read(file.readBytes())

    private fun ascii(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
}
