package app.breez.score

import app.breez.audio.DetectorEvent
import app.breez.audio.DetectorResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesTest {
    private val cal = Calibration(neutralPitch = 0f, chinUpPitch = 20f, noiseFloorDb = -55f)

    private fun det(
        actuation: Long? = 3100, start: Long? = 3000, end: Long? = 7000, next: Long? = 13000, breath: Boolean = true,
    ) = DetectorResult(
        listOfNotNull(
            actuation?.let { DetectorEvent("actuation", it, 0.9f) },
            start?.let { DetectorEvent("inhale_start", it, 0.8f) },
            end?.let { DetectorEvent("inhale_end", it, 0.8f) },
            next?.let { DetectorEvent("next_breath", it, 0.6f) },
        ),
        noiseFloorDb = -50f, breathHeard = breath,
    )

    private fun Score.status() = steps.map { it.status }
    private val allOk = listOf(StepStatus.OK, StepStatus.OK, StepStatus.OK, StepStatus.OK)

    @Test fun goodPuffIsAllOk() {
        val s = Rules.score(det(), pitchAtPress = 18f, cal = cal)
        assertEquals(allOk, s.status())
        assertEquals("all_ok", s.fix)
        assertEquals(4, s.stepsOk)
    }

    // Step 1: press vs inhale start, OK in [-200, +500] ms
    @Test fun step1Boundaries() {
        assertEquals(StepStatus.OK, Rules.coordination(-200).status)
        assertEquals(StepStatus.OK, Rules.coordination(500).status)
        assertEquals("early", Rules.coordination(-201).code)
        assertEquals("late", Rules.coordination(501).code)
        assertEquals(StepStatus.UNKNOWN, Rules.coordination(null).status)
    }

    @Test fun earlyPress() {
        val s = Rules.score(det(actuation = 2100), 18f, cal) // 900 ms before breathing in
        assertEquals(StepStatus.BAD, s.steps[0].status)
        assertEquals(-900f, s.steps[0].value)
        assertEquals("early", s.fix)
    }

    @Test fun latePress() = assertEquals("late", Rules.score(det(actuation = 3600), 18f, cal).fix)

    // Step 2: inhale >= 3000 ms
    @Test fun step2() {
        assertEquals(StepStatus.OK, Rules.inhale(3000).status)
        assertEquals("short", Rules.inhale(2999).code)
        assertEquals("short", Rules.score(det(end = 5000), 18f, cal).fix)
    }

    // Step 3: hold >= 5000 ms, unknown if an event is missing
    @Test fun step3() {
        assertEquals(StepStatus.OK, Rules.hold(5000).status)
        assertEquals("nohold", Rules.hold(4999).code)
        assertEquals("nohold", Rules.score(det(next = 9000), 18f, cal).fix)
        assertEquals(StepStatus.UNKNOWN, Rules.score(det(next = null), 18f, cal).steps[2].status)
    }

    // Step 4: relative to calibration; >= 40% of the way and closer to chin-up than neutral
    @Test fun step4() {
        assertEquals(StepStatus.OK, Rules.chinUp(20f, cal).status)
        assertEquals(StepStatus.OK, Rules.chinUp(25f, cal).status) // past chin-up still OK
        assertEquals(StepStatus.OK, Rules.chinUp(11f, cal).status) // 55%
        assertEquals("headdown", Rules.chinUp(9f, cal).code) // 45%: over 40% but closer to neutral
        assertEquals("headdown", Rules.chinUp(-5f, cal).code)
        assertEquals("headdown", Rules.score(det(), 2f, cal).fix)
    }

    @Test fun step4SignDoesNotMatter() {
        val flipped = Calibration(neutralPitch = 0f, chinUpPitch = -20f, noiseFloorDb = -55f)
        assertEquals(StepStatus.OK, Rules.chinUp(-18f, flipped).status)
        assertEquals("headdown", Rules.chinUp(-2f, flipped).code)
    }

    @Test fun step4Unknown() {
        assertEquals(StepStatus.UNKNOWN, Rules.chinUp(null, cal).status) // face not seen
        assertEquals(StepStatus.UNKNOWN, Rules.chinUp(10f, null).status) // not calibrated
        assertEquals(StepStatus.UNKNOWN, Rules.chinUp(1f, Calibration(0f, 2f, -50f)).status) // span too small
    }

    @Test fun noPressStops() {
        val s = Rules.score(det(actuation = null), 18f, cal)
        assertEquals("no_press", s.fix)
        assertEquals(List(4) { StepStatus.UNKNOWN }, s.status())
    }

    @Test fun noBreathStops() = assertEquals("no_breath", Rules.score(det(breath = false), 18f, cal).fix)

    @Test fun missingInhaleStartMakesSteps1And2Unknown() {
        val s = Rules.score(det(start = null), 18f, cal)
        assertEquals(StepStatus.UNKNOWN, s.steps[0].status)
        assertEquals(StepStatus.UNKNOWN, s.steps[1].status)
        assertNull("no failure but not all measured -> no fix", s.fix)
    }

    @Test fun fixPriorityIsCoordinationThenChinThenHoldThenInhale() {
        // everything wrong: early press, head down, short hold, short inhale
        assertEquals("early", Rules.score(det(actuation = 2000, end = 4000, next = 5000), 2f, cal).fix)
        assertEquals("headdown", Rules.score(det(end = 4000, next = 5000), 2f, cal).fix)
        assertEquals("nohold", Rules.score(det(end = 4000, next = 5000), 18f, cal).fix)
        assertEquals("short", Rules.score(det(end = 4000), 18f, cal).fix)
    }
}
