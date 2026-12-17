package app.breez.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PitchTest {
    /** Column-major 4x4 rotation about x by [deg]. */
    private fun rotX(deg: Double, transposed: Boolean = false): FloatArray {
        val r = Math.toRadians(deg); val c = cos(r).toFloat(); val s = sin(r).toFloat()
        // row-major rows: [1,0,0],[0,c,-s],[0,s,c]
        val rows = arrayOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, c, -s), floatArrayOf(0f, s, c))
        val m = FloatArray(16); m[15] = 1f
        for (row in 0..2) for (col in 0..2) {
            val v = if (transposed) rows[col][row] else rows[row][col]
            m[col * 4 + row] = v
        }
        return m
    }

    @Test fun identityIsZero() = assertEquals(0f, Pitch.fromMatrix(rotX(0.0)), 1e-4f)
    @Test fun readsRotationAboutX() = assertEquals(20f, Pitch.fromMatrix(rotX(20.0)), 1e-3f)
    @Test fun transposeOnlyFlipsSign() = assertEquals(-20f, Pitch.fromMatrix(rotX(20.0, transposed = true)), 1e-3f)

    @Test fun foldsFlippedAxisNearZero() {
        // z axis pointing away (r22 ~ -1) must not jump to ~180 degrees
        val m = rotX(170.0)
        assertEquals(-10f, Pitch.fromMatrix(m), 1e-3f)
    }

    @Test fun nearestAndMean() {
        val s = listOf(PitchSample(1000, 5f), PitchSample(1100, null), PitchSample(1200, 7f))
        assertEquals(7f, Pitch.nearest(s, 1150)!!, 0f)
        assertNull(Pitch.nearest(s, 2000))
        assertEquals(6f, Pitch.mean(s)!!, 1e-4f)
        assertNull(Pitch.mean(listOf(PitchSample(1, null), PitchSample(2, null), PitchSample(3, 1f))))
        assertEquals(2f / 3f, Pitch.faceFraction(s), 1e-4f)
    }
}
