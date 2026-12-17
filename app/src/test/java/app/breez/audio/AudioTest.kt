package app.breez.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioTest {
    @Test fun wavRoundTrip() {
        val pcm = ShortArray(1600) { (sin(2 * PI * 440 * it / 16000) * 10000).toInt().toShort() }
        val bytes = WavWriter.toBytes(pcm)
        assertEquals(44 + 3200, bytes.size)
        val back = WavReader.read(bytes)
        assertEquals(16000, back.sampleRate)
        assertArrayEquals(pcm, back.pcm)
    }

    @Test fun readerSkipsExtraChunks() {
        val pcm = shortArrayOf(1, -2, 3)
        val plain = WavWriter.toBytes(pcm)
        // insert a 4-byte LIST chunk between fmt and data
        val list = "LIST".toByteArray() + byteArrayOf(4, 0, 0, 0) + "abcd".toByteArray()
        val withList = plain.copyOfRange(0, 36) + list + plain.copyOfRange(36, plain.size)
        assertArrayEquals(pcm, WavReader.read(withList).pcm)
    }

    @Test fun recordingNameMatchesContract() {
        assertEquals("S03_d15_fan_early_r07.wav", RecordingName.of(3, 15, "fan", "early", 7))
        assertEquals("S12_d30_street_headdown_r10.wav", RecordingName.of(12, 30, "street", "headdown", 10))
    }

    @Test fun levels() {
        assertEquals(-96f, Level.dbfs(ShortArray(100)), 0f)
        val full = ShortArray(100) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        assertEquals(0f, Level.dbfs(full), 0.01f)
        assertEquals(0f, Level.meter(-70f), 0f)
        assertEquals(1f, Level.meter(0f), 0f)
    }
}
