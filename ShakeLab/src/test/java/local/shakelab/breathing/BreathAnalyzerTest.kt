package local.shakelab.breathing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Signal-chain tests on displacement series (no images). */
class BreathAnalyzerTest {
    private fun feed(a: BreathAnalyzer, seconds: Int, fps: Float = 15f, noise: Float = .2f, seed: Int = 3,
                     y: (Double) -> Double): List<BreathPhase> {
        val rng = Random(seed)
        val phases = mutableListOf<BreathPhase>()
        var t = 0.0
        var walk = 0.0
        while (t < seconds * 1000) {
            walk += noise * (rng.nextDouble() * 2 - 1)
            a.push(t.toLong(), y(t / 1000) + walk, FrameQuality(true, noise / 1.7f, fps))
            phases += a.phaseAt(t.toLong())
            t += 1000.0 / fps
        }
        return phases
    }

    @Test fun lostSignalRequiresFreshCycles() {
        val a = BreathAnalyzer()
        feed(a, 30) { 6 * sin(2 * PI * it / 4) }
        assertTrue(a.rate(30000).first != null)
        val count = a.breathCount
        for (t in 30000L..32000L step 100) a.push(t, 0.0, FrameQuality(false, .1f, 10f))
        assertNull(a.rate(32000).first)
        a.push(32100, 20.0, FrameQuality(true, .1f, 10f))
        assertEquals(BreathPhase.ACQUIRING, a.phaseAt(32100))
        assertEquals(count, a.breathCount)
        for (t in 32200L..62000L step 100)
            a.push(t, 20 + 6 * sin(2 * PI * t / 3000), FrameQuality(true, .1f, 10f))
        assertEquals(20f, a.rate(62000).first!!, 1f)
    }

    @Test fun ratesAcrossTheRange() {
        for (bpm in listOf(6.0, 12.0, 20.0, 30.0)) {
            val a = BreathAnalyzer()
            feed(a, 90) { s -> 6 * sin(2 * PI * bpm / 60 * s) }
            val (rate, n) = a.rate(90_000)
            assertTrue("bpm $bpm measured $rate from $n cycles", rate != null && kotlin.math.abs(rate - bpm) < 1.0)
        }
    }

    @Test fun flatSignalIsNoMovementNotBreaths() {
        val a = BreathAnalyzer()
        val phases = feed(a, 40) { 0.0 }
        assertEquals(0, a.breathCount)
        assertNull(a.rate(40_000).first)
        assertTrue(phases.takeLast(100).all { it == BreathPhase.NO_MOVEMENT })
    }

    @Test fun invalidSamplesBlockCycleValidation() {
        val a = BreathAnalyzer()
        var t = 0L
        while (t < 60_000) {
            val valid = (t / 1000) % 3 != 0L  // a third of the time invalid
            a.push(t, 6 * sin(2 * PI * .25 * t / 1000), FrameQuality(valid, .1f, 15f))
            t += 66
        }
        assertEquals(0, a.breathCount)
    }

    @Test fun inhaleIsUpAndExhaleIsDown() {
        val a = BreathAnalyzer()
        var t = 0.0
        val seen = mutableMapOf<String, Int>()
        while (t < 60_000) {
            val s = t / 1000
            val y = 6 * sin(2 * PI * .2 * s)
            val p = a.phaseAt(t.toLong())
            val rising = kotlin.math.cos(2 * PI * .2 * (s - .8)) > .3   // filters, threshold crossing and 200 ms debounce: ~0.8 s
            val falling = kotlin.math.cos(2 * PI * .2 * (s - .8)) < -.3
            if (t > 10_000 && p == BreathPhase.INHALATION) seen.merge(if (rising) "ok" else if (falling) "wrong" else "edge", 1, Int::plus)
            if (t > 10_000 && p == BreathPhase.EXHALATION) seen.merge(if (falling) "ok" else if (rising) "wrong" else "edge", 1, Int::plus)
            a.push(t.toLong(), y, FrameQuality(true, .05f, 15f))
            t += 1000.0 / 15
        }
        assertTrue("phases $seen", (seen["wrong"] ?: 0) == 0 && (seen["ok"] ?: 0) > 400)
    }
}
