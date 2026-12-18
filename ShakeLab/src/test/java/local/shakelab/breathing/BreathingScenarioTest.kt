package local.shakelab.breathing

import local.shakelab.breathing.SyntheticScene.Gt
import local.shakelab.breathing.SyntheticScene.Hand
import local.shakelab.breathing.SyntheticScene.Segment
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * End-to-end scenarios: rendered frames -> OpenCV LK -> filters -> state machine -> rate.
 * Ground truth comes from the rendering script. Results are written to
 * build/reports/breathing/scenarios.md. These are synthetic scenes; they do not establish
 * accuracy on people.
 */
class BreathingScenarioTest {
    data class Result(
        val name: String, val gtCycles: Int, val counted: Int, val gtBpm: Float?, val bpm: Float?,
        val phaseAgreement: Float, val certain: Float, val noMovementInHold: Float?, val movingInHold: Float?,
        val uncertainInWindow: Float?, val msPerFrame: Float, val frames: Int,
    )

    companion object {
        private val results = mutableListOf<Result>()

        @BeforeClass @JvmStatic fun load() { nu.pattern.OpenCV.loadLocally() }

        @AfterClass @JvmStatic fun report() {
            val f = { v: Float? -> v?.let { "%.2f".format(Locale.US, it) } ?: "—" }
            val p = { v: Float? -> v?.let { "%.0f%%".format(Locale.US, it * 100) } ?: "—" }
            val text = buildString {
                appendLine("# Breathing scenarios (synthetic rendered frames)")
                appendLine()
                appendLine("| Scenario | GT cycles | Counted | GT bpm | Measured bpm | Phase agreement | Certain frames | No-movement in hold | In/Ex in hold | Uncertain in window | ms/frame |")
                appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
                for (r in results) appendLine("| ${r.name} | ${r.gtCycles} | ${r.counted} | ${f(r.gtBpm)} | ${f(r.bpm)} | " +
                    "${p(r.phaseAgreement)} | ${p(r.certain)} | ${p(r.noMovementInHold)} | ${p(r.movingInHold)} | ${p(r.uncertainInWindow)} | ${f(r.msPerFrame)} |")
            }
            File("build/reports/breathing").mkdirs()
            File("build/reports/breathing/scenarios.md").writeText(text)
            println(text)
        }

        fun breaths(n: Int, inhale: Long = 1600, exhale: Long = 2200, pause: Long = 200, level: Float = 1f) =
            (0 until n).flatMap { listOf(Segment(Gt.INHALE, inhale, level), Segment(Gt.EXHALE, exhale, 0f), Segment(Gt.STILL, pause, 0f)) }
    }

    private class Run(val obs: List<BreathingObservation>, val ms: Float, val debug: List<String>)

    private fun run(scene: SyntheticScene, exclusions: Boolean = true, fps: Float = 15f, seed: Int = 7): Run {
        val detector = BreathingDetector()
        val rng = Random(seed)
        val debug = mutableListOf<String>()
        detector.onDebug = { debug += it }
        val bytes = ByteArray(SyntheticScene.W * SyntheticScene.H)
        val mat = Mat(SyntheticScene.H, SyntheticScene.W, CvType.CV_8UC1)
        val out = mutableListOf<BreathingObservation>()
        var t = 0.0
        var spent = 0L
        while (t < scene.durationMs) {
            val ms = t.toLong()
            t += 1000.0 / fps + rng.nextDouble(-8.0, 8.0)
            if (rng.nextFloat() < .03f) continue  // dropped frame
            scene.render(ms, bytes)
            mat.put(0, 0, bytes)
            val start = System.nanoTime()
            out += detector.update(mat, ms, scene.pose(ms), if (exclusions) scene.exclusions(ms) else emptyList())
            spent += System.nanoTime() - start
        }
        detector.close()
        mat.release()
        return Run(out, spent / 1e6f / out.size, debug)
    }

    private fun evaluate(name: String, scene: SyntheticScene, r: Run, gtBpm: Float?, hold: LongRange? = null,
                         window: LongRange? = null): Result {
        val last = r.obs.last()
        // Cycles that start after the 3 s warm-up and end at least 2.5 s before the run ends.
        val gtCycles = scene.cyclesBefore(last.tMs - 2500, from = 3000)
        var agree = 0; var compared = 0
        for (o in r.obs) {
            if (o.phase != BreathPhase.INHALATION && o.phase != BreathPhase.EXHALATION) continue
            // Phase labels lag the true motion by filter delay + debounce (~0.6 s), so a label
            // agrees if it matches the truth at t, t-350 ms or t-700 ms.
            val truths = listOf(0L, 350L, 700L).map { scene.truth(o.tMs - it) }
            if (truths.all { it == Gt.STILL }) continue
            compared++
            val want = if (o.phase == BreathPhase.INHALATION) Gt.INHALE else Gt.EXHALE
            if (want in truths) agree++
        }
        val certain = r.obs.count { it.certain }.toFloat() / r.obs.size
        val inHold = hold?.let { h -> r.obs.filter { it.tMs in h } }
        val inWindow = window?.let { w -> r.obs.filter { it.tMs in w } }
        return Result(name, gtCycles, last.breathCount, gtBpm, last.breathsPerMinute,
            if (compared == 0) 0f else agree.toFloat() / compared, certain,
            inHold?.let { l -> l.count { it.phase == BreathPhase.NO_MOVEMENT }.toFloat() / l.size },
            inHold?.let { l -> l.count { it.phase == BreathPhase.INHALATION || it.phase == BreathPhase.EXHALATION }.toFloat() / l.size },
            inWindow?.let { l -> l.count { !it.certain }.toFloat() / l.size },
            r.ms, r.obs.size).also { results += it; diagnose(name, scene, r) }
    }

    private fun diagnose(name: String, scene: SyntheticScene, r: Run) {
        val phases = r.obs.groupingBy { it.phase }.eachCount().entries.joinToString { "${it.key.name}=${it.value}" }
        val reasons = r.obs.filter { !it.certain }.groupingBy { it.reason }.eachCount().entries.sortedByDescending { it.value }
            .take(4).joinToString { "${it.key}=${it.value}" }
        val cycles = r.obs.flatMap { it.events }.filter { it.type == BreathEventType.CYCLE }
            .joinToString(" ") { "%.1f-%.1f".format(Locale.US, it.startMs / 1000f, it.endMs / 1000f) }
        val pts = r.obs.map { it.trackedPoints }.average()
        val conf = r.obs.map { it.confidence }.average()
        val thr = r.obs.map { it.amplitudeThreshold }.average()
        val noise = r.obs.map { it.noiseAmplitude }.average()
        println(String.format(Locale.US, "[%s] pts=%.0f conf=%.2f thr=%.2f noiseAmp=%.2f\n  phases: %s\n  uncertain: %s\n  cycles: %s\n  %s",
            name, pts, conf, thr, noise, phases, reasons, cycles, r.debug.joinToString("\n  ")))
    }

    private fun assertNear(label: String, expected: Float, actual: Float?, tolerance: Float) {
        assertTrue("$label: expected $expected ± $tolerance, got $actual", actual != null && abs(actual - expected) <= tolerance)
    }

    private fun noHoldClaims(r: Run) {
        for (o in r.obs) assertTrue("Must not claim a breath-hold: ${o.reason}",
            !o.reason.contains("breath-hold", ignoreCase = true) || o.reason.contains("not a confirmed breath-hold"))
    }

    @Test fun normalBreathing() {
        val scene = SyntheticScene(1).apply { script(breaths(16)) }
        val r = run(scene)
        val res = evaluate("Normal 15 bpm", scene, r, 15f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", abs(res.counted - res.gtCycles) <= 1)
        assertNear("bpm", 15f, res.bpm, 1.5f)
        assertTrue("phase agreement ${res.phaseAgreement}", res.phaseAgreement >= .75f)
        assertTrue("certain ${res.certain}", res.certain >= .7f)
    }

    @Test fun shallowBreathing() {
        // Half the normal amplitude: about 0.5 px peak-to-peak at the shoulders.
        val scene = SyntheticScene(2).apply { amplitudePx = .5f; script(breaths(16, 1500, 1800, 700)) }
        val r = run(scene)
        val res = evaluate("Shallow (0.5 px) 15 bpm", scene, r, 15f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted <= res.gtCycles + 1)
    }

    @Test fun deepInhalationAndExhalation() {
        val seq = breaths(4) + listOf(Segment(Gt.INHALE, 4000, 4f), Segment(Gt.EXHALE, 5000, 0f), Segment(Gt.STILL, 600, 0f)) +
            breaths(4) + listOf(Segment(Gt.INHALE, 4000, 4f), Segment(Gt.EXHALE, 5000, 0f), Segment(Gt.STILL, 600, 0f)) + breaths(3)
        val scene = SyntheticScene(3).apply { script(seq) }
        val r = run(scene)
        val res = evaluate("Deep inhale / exhale", scene, r, null)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", abs(res.counted - res.gtCycles) <= 1)
        assertTrue("phase agreement ${res.phaseAgreement}", res.phaseAgreement >= .7f)
    }

    @Test fun breathHoldIsNotConfirmed() {
        val seq = breaths(5) + listOf(Segment(Gt.INHALE, 3000, 3f), Segment(Gt.STILL, 15000, 3f), Segment(Gt.EXHALE, 4000, 0f),
            Segment(Gt.STILL, 400, 0f)) + breaths(5)
        val scene = SyntheticScene(4).apply { script(seq) }
        val holdStart = 5 * 4000L + 3000
        val r = run(scene)
        val res = evaluate("Breath-hold 15 s", scene, r, null, hold = holdStart + 6500 until holdStart + 15000)
        noHoldClaims(r)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", abs(res.counted - res.gtCycles) <= 1)
        assertTrue("no-movement during hold ${res.noMovementInHold}", res.noMovementInHold!! >= .6f)
        assertTrue("in/ex during hold ${res.movingInHold}", res.movingInHold!! <= .1f)
        val duringHold = r.obs.flatMap { it.events }.filter { it.type == BreathEventType.CYCLE && it.endMs in holdStart + 1000 until holdStart + 15000 }
        assertTrue("cycles counted inside the hold: $duringHold", duringHold.isEmpty())
    }

    @Test fun stillPersonGivesNoBreaths() {
        val scene = SyntheticScene(5).apply { script(listOf(Segment(Gt.STILL, 60000, 0f))) }
        val r = run(scene)
        val res = evaluate("Still, no breathing", scene, r, null, hold = 10000L until 60000L)
        noHoldClaims(r)
        assertEquals(0, res.counted)
        assertTrue("no-movement ${res.noMovementInHold}", res.noMovementInHold!! >= .6f)
        assertTrue("in/ex ${res.movingInHold}", res.movingInHold!! <= .1f)
    }

    private fun waving(from: Long, to: Long, y: Float, inhaler: Boolean = false): (Long) -> List<Hand> = { t ->
        if (t in from until to) listOf(Hand(240f + 110f * sin(2 * PI * 1.2 * t / 1000).toFloat(), y, inhaler)) else emptyList()
    }

    @Test fun handMovementWithHandBoxes() {
        val scene = SyntheticScene(6).apply { script(breaths(16)); hands = waving(15000, 45000, 300f) }
        val r = run(scene)
        val res = evaluate("Hand waving, boxes given", scene, r, 15f, window = 15000L until 45000L)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", abs(res.counted - res.gtCycles) <= 1)
        assertNear("bpm", 15f, res.bpm, 2f)
    }

    @Test fun handMovementWithoutHandBoxes() {
        val scene = SyntheticScene(6).apply { script(breaths(16)); hands = waving(15000, 45000, 300f) }
        val r = run(scene, exclusions = false)
        val res = evaluate("Hand waving, no boxes", scene, r, 15f, window = 15000L until 45000L)
        assertTrue("false counts: ${res.counted} vs ${res.gtCycles}", res.counted <= res.gtCycles + 1)
    }

    @Test fun inhalerUsage() {
        // Raise hand + inhaler over the chest, shake it, bring it to the mouth, deep inhale, hold, exhale.
        val seq = breaths(4) + listOf(Segment(Gt.STILL, 6000, 0f), Segment(Gt.INHALE, 4000, 3.5f),
            Segment(Gt.STILL, 8000, 3.5f), Segment(Gt.EXHALE, 4000, 0f), Segment(Gt.STILL, 400, 0f)) + breaths(5)
        val scene = SyntheticScene(7).apply {
            script(seq)
            hands = { t ->
                when (t) {
                    in 14000L until 18000L -> listOf(Hand(300f, 300f - 20f * sin(2 * PI * 3.0 * t / 1000).toFloat(), true))
                    // Mouthpiece at the mouth (y≈105): the gripping hand sits over the chin and upper chest.
                    in 18000L until 20000L -> { val f = (t - 18000) / 2000f; listOf(Hand(300f - 60f * f, 300f - 130f * f, true)) }
                    in 20000L until 36000L -> listOf(Hand(240f, 170f, true))
                    in 36000L until 38000L -> { val f = (t - 36000) / 2000f; listOf(Hand(240f + 80f * f, 170f + 170f * f, true)) }
                    else -> emptyList()
                }
            }
        }
        val holdStart = 16000L + 6000 + 4000
        val r = run(scene)
        val res = evaluate("Inhaler use (shake, inhale, hold)", scene, r, null, hold = holdStart + 6000 until holdStart + 8000,
            window = 14000L until 22000L)
        noHoldClaims(r)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted <= res.gtCycles + 1 && res.counted >= res.gtCycles - 2)
    }

    @Test fun cameraTremorIsCompensated() {
        val scene = SyntheticScene(8).apply {
            script(breaths(16))
            camera = { t -> val s = t / 1000.0
                (1.5 * sin(2 * PI * 1.3 * s) + .8 * sin(2 * PI * 2.9 * s + 1)).toFloat() to
                (1.2 * sin(2 * PI * 1.7 * s + 2) + .7 * sin(2 * PI * 3.3 * s)).toFloat() }
        }
        val r = run(scene)
        val res = evaluate("Camera tremor ±2 px", scene, r, 15f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", abs(res.counted - res.gtCycles) <= 1)
        assertNear("bpm", 15f, res.bpm, 2f)
    }

    @Test fun cameraPanGivesUncertain() {
        val pan = { t: Long, start: Long -> ((t - start).coerceIn(0, 1000) / 1000f) * 40f }
        val scene = SyntheticScene(9).apply {
            script(breaths(16))
            camera = { t -> (pan(t, 20000) - pan(t, 40000)) to .5f * pan(t, 20000) }
        }
        val r = run(scene)
        val res = evaluate("Camera pans 40 px", scene, r, 15f, window = 20000L until 21000L)
        val second = r.obs.filter { it.tMs in 40000L until 41000L }.count { !it.certain }.toFloat() /
            r.obs.count { it.tMs in 40000L until 41000L }
        // The speed filter needs ~0.4 s to rise, so the start of each pan may still be measured
        // (compensated by the background). What matters is no invented breaths.
        assertTrue("uncertain during first pan ${res.uncertainInWindow}", res.uncertainInWindow!! >= .6f)
        assertTrue("uncertain during second pan $second", second >= .6f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted in res.gtCycles - 4..res.gtCycles)
    }

    @Test fun bodySwayAndReposition() {
        val scene = SyntheticScene(10).apply {
            script(breaths(16))
            sway = { t -> val s = t / 1000.0
                val jump = if (t >= 30000) ((t - 30000).coerceAtMost(600) / 600f) * 50f else 0f
                (6 * sin(2 * PI * .03 * s)).toFloat() + jump to (3 * sin(2 * PI * .02 * s)).toFloat() + .4f * jump }
        }
        val r = run(scene)
        val res = evaluate("Slow sway + 50 px reposition", scene, r, 15f, window = 30000L until 30600L)
        assertTrue("uncertain during reposition ${res.uncertainInWindow}", res.uncertainInWindow!! >= .8f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted in res.gtCycles - 3..res.gtCycles + 1)
    }

    @Test fun landmarkLossAndReacquisition() {
        val scene = SyntheticScene(11).apply {
            script(breaths(16))
            poseDropouts = listOf(20000L until 21500L, 35000L until 41000L)
        }
        val r = run(scene)
        val res = evaluate("Pose lost 1.5 s and 6 s", scene, r, 15f, window = 38000L until 41000L)
        val shortGap = r.obs.filter { it.tMs in 20200L until 21600L }
        assertTrue("ROI held through the short gap", shortGap.all { it.roi != null })
        assertTrue("ROI dropped during the long gap", r.obs.any { it.tMs in 38000L until 41000L && it.phase == BreathPhase.ACQUIRING && it.roi == null })
        assertTrue("reacquired", r.obs.filter { it.tMs > 50000 }.any { it.roi != null && it.certain })
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted in res.gtCycles - 4..res.gtCycles + 1)
    }

    @Test fun darkSceneIsUncertain() {
        val scene = SyntheticScene(12).apply { script(breaths(10)); gain = .15f; offset = 5f; noiseSigma = 3f }
        val r = run(scene)
        val res = evaluate("Very dark", scene, r, null)
        assertTrue("certain ${res.certain}", res.certain <= .05f)
        assertEquals(0, res.counted)
    }

    @Test fun noisyLowContrastDoesNotInventBreaths() {
        val scene = SyntheticScene(13).apply { script(listOf(Segment(Gt.STILL, 45000, 0f))); gain = .35f; offset = 60f; noiseSigma = 6f }
        val r = run(scene)
        val res = evaluate("Noisy low contrast, no breathing", scene, r, null)
        assertTrue("false counts ${res.counted}", res.counted <= 1)
    }

    @Test fun noSegmentationMask() {
        val scene = SyntheticScene(15).apply { provideMask = false; script(breaths(16)) }
        val r = run(scene)
        val res = evaluate("Normal, no person mask", scene, r, 15f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted <= res.gtCycles + 1)
    }

    @Test fun plainShirt() {
        val scene = SyntheticScene(14).apply { plainShirt(); script(breaths(16)) }
        val r = run(scene)
        val res = evaluate("Plain low-texture shirt", scene, r, 15f)
        assertTrue("count ${res.counted} vs ${res.gtCycles}", res.counted <= res.gtCycles + 1)
        // While breathing continues, the module must not claim there is no movement.
        val claimed = r.obs.count { it.phase == BreathPhase.NO_MOVEMENT }.toFloat() / r.obs.size
        assertTrue("false no-movement $claimed", claimed <= .05f)
    }
}
