package local.shakelab.breathing

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * Renders grey test frames of a textured torso whose texture is warped by a known breathing
 * waveform. The detector sees only the pixels (plus noisy pose landmarks, like MediaPipe would
 * give), so tests exercise the real optical flow and signal chain against a known ground truth.
 * This is a test scene, not a person: it cannot show how clothing, skin or real lighting behave.
 */
class SyntheticScene(val seed: Int = 1) {
    companion object {
        const val W = 480
        const val H = 360
        private const val M = 80
        const val CX = 240f
        const val SHOULDER_Y = 172f
        const val SW = 180f
    }

    enum class Gt { INHALE, EXHALE, STILL }
    data class Segment(val gt: Gt, val ms: Long, val level: Float)
    data class Hand(val x: Float, val y: Float, val inhaler: Boolean)

    private val rng = Random(seed)
    private val pixelNoise = java.util.Random(seed * 7919L)
    private val background = noise(W + 2 * M, H + 2 * M, listOf(28 to 55f, 7 to 28f), 128f)
    private var fabric = noise(W, H, listOf(11 to 30f, 3 to 16f), 120f)
    private val skin = noise(W, H, listOf(9 to 14f, 3 to 7f), 168f)
    private val handSkin = noise(120, 160, listOf(6 to 18f, 2 to 9f), 175f)

    var amplitudePx = 1.0f
    var gain = 1f
    var offset = 0f
    var noiseSigma = 1.5f
    var camera: (Long) -> Pair<Float, Float> = { 0f to 0f }
    var sway: (Long) -> Pair<Float, Float> = { 0f to 0f }
    var hands: (Long) -> List<Hand> = { emptyList() }
    var poseDropouts: List<LongRange> = emptyList()
    var poseJitterPx = 2f
    var provideMask = true
    private var script: List<Pair<Long, Segment>> = emptyList()
    var durationMs = 0L
        private set

    fun plainShirt() { fabric = noise(W, H, listOf(40 to 6f, 3 to 2f), 120f) }

    fun script(segments: List<Segment>) {
        var t = 0L
        script = segments.map { s -> (t to s).also { t += s.ms } }
        durationMs = t
    }

    /** Breathing level at [t] (raised-cosine transitions between segment levels). */
    fun level(t: Long): Float {
        var previous = 0f
        for ((start, s) in script) {
            if (t < start + s.ms) {
                val f = ((t - start).toFloat() / s.ms).coerceIn(0f, 1f)
                return previous + (s.level - previous) * (1 - cos(PI.toFloat() * f)) / 2
            }
            previous = s.level
        }
        return previous
    }

    fun truth(t: Long): Gt = script.firstOrNull { (start, s) -> t >= start && t < start + s.ms }?.second?.gt ?: Gt.STILL

    /** Completed inhale→exhale cycles whose inhale starts at or after [from] and that end by [t]. */
    fun cyclesBefore(t: Long, from: Long = 0): Int {
        var n = 0
        var inhaled = false
        for ((start, s) in script) {
            if (start + s.ms > t) break
            when (s.gt) {
                Gt.INHALE -> inhaled = start >= from
                Gt.EXHALE -> if (inhaled) { n++; inhaled = false }
                Gt.STILL -> {}
            }
        }
        return n
    }

    private fun noise(w: Int, h: Int, octaves: List<Pair<Int, Float>>, base: Float): FloatArray {
        val out = FloatArray(w * h) { base }
        for ((cell, amp) in octaves) {
            val gw = w / cell + 2; val gh = h / cell + 2
            val grid = FloatArray(gw * gh) { rng.nextFloat() * 2 - 1 }
            for (y in 0 until h) for (x in 0 until w) {
                val fx = x.toFloat() / cell; val fy = y.toFloat() / cell
                val ix = fx.toInt(); val iy = fy.toInt()
                val ax = fx - ix; val ay = fy - iy
                val sx = ax * ax * (3 - 2 * ax); val sy = ay * ay * (3 - 2 * ay)
                val a = grid[iy * gw + ix]; val b = grid[iy * gw + ix + 1]
                val c = grid[(iy + 1) * gw + ix]; val d = grid[(iy + 1) * gw + ix + 1]
                out[y * w + x] += amp * ((a * (1 - sx) + b * sx) * (1 - sy) + (c * (1 - sx) + d * sx) * sy)
            }
        }
        return out
    }

    private fun sample(tex: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, w - 1.001f); val cy = y.coerceIn(0f, h - 1.001f)
        val ix = cx.toInt(); val iy = cy.toInt()
        val ax = cx - ix; val ay = cy - iy
        val i = iy * w + ix
        return (tex[i] * (1 - ax) + tex[i + 1] * ax) * (1 - ay) + (tex[i + w] * (1 - ax) + tex[i + w + 1] * ax) * ay
    }

    private fun top(x: Float): Float {
        val d = abs(x - CX)
        return when {
            d <= 28 -> 100f
            d <= 118 -> 158f + .0035f * (d - 28) * (d - 28)
            d <= 125 -> 186f + (d - 118) * 6
            else -> Float.POSITIVE_INFINITY
        }
    }

    private fun weight(y: Float) = if (y < 160) .5f else (1 - (y - 160) / 400).coerceIn(.35f, 1f)
    private fun inHead(x: Float, y: Float): Boolean {
        val dx = (x - CX) / 44; val dy = (y - 75) / 56
        return dx * dx + dy * dy <= 1
    }

    private fun handBox(hand: Hand): Roi {
        val r = Roi(hand.x - 32, hand.y - 40, hand.x + 32, hand.y + 40)
        return if (hand.inhaler) Roi(r.left, hand.y - 95, r.right, r.bottom) else r
    }

    fun render(t: Long, out: ByteArray) {
        val b = level(t) * amplitudePx
        val (camX, camY) = camera(t)
        val (sx, sy) = sway(t)
        val visibleHands = hands(t)
        val noise = pixelNoise
        for (v in 0 until H) for (u in 0 until W) {
            val px = u - camX; val py = v - camY
            var value: Float
            val bx = px - sx; val by = py - sy
            val w = weight(by)
            val qx = bx - b * .2f * (bx - CX) / 90 * w
            val qy = by + b * w
            value = if (inHead(qx, qy)) sample(skin, W, H, qx, qy)
            else if (qy >= top(qx) && qy < H + 40) sample(fabric, W, H, qx, qy.coerceAtMost(H - 1f))
            else sample(background, W + 2 * M, H + 2 * M, px + M, py + M)
            for (hand in visibleHands) {
                val hx = (px - hand.x) / 32; val hy = (py - hand.y) / 40
                if (hx * hx + hy * hy <= 1) value = sample(handSkin, 120, 160, px - hand.x + 60, py - hand.y + 80)
                else if (hand.inhaler && abs(px - hand.x) < 12 && py in hand.y - 95..hand.y - 30)
                    value = 70f + 6 * sin(py * .7f)
            }
            val g = gain * value + offset + noiseSigma * noise.nextGaussian().toFloat()
            out[v * W + u] = g.coerceIn(0f, 255f).toInt().toByte()
        }
    }

    /** Hand / inhaler boxes as a hand landmarker would report them, [lagMs] late. */
    fun exclusions(t: Long, lagMs: Long = 200): List<Roi> {
        val (camX, camY) = camera(t - lagMs)
        return hands(t - lagMs).map { handBox(it).translate(camX, camY) }
    }

    private fun lm(x: Float, y: Float, vis: Float, jitter: Random) =
        PoseLandmark(x + poseJitterPx * jitter.nextGaussianF(), y + poseJitterPx * jitter.nextGaussianF(), vis)

    private fun Random.nextGaussianF(): Float {
        val u = nextDouble().coerceAtLeast(1e-12); val v = nextDouble()
        return (kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * cos(2 * PI * v)).toFloat()
    }

    /** Pose as a 5 Hz landmarker would deliver it: computed on an earlier frame, with jitter. */
    fun pose(t: Long, intervalMs: Long = 200, latencyMs: Long = 60): PoseInput? {
        val tp = floor((t - latencyMs).toDouble() / intervalMs).toLong() * intervalMs
        if (tp < 0) return null
        if (poseDropouts.any { tp in it }) return PoseInput(tp, emptyList())
        val jitter = Random(tp.toInt() * 31 + seed)
        val b = level(tp) * amplitudePx
        val (camX, camY) = camera(tp)
        val (sx, sy) = sway(tp)
        fun at(x: Float, y: Float, vis: Float, w: Float) =
            lm(x + sx + camX + b * .2f * (x - CX) / 90 * w, y + sy + camY - b * w, vis, jitter)
        val points = MutableList(33) { PoseLandmark(0f, 0f, 0f) }
        points[0] = at(CX, 85f, .99f, .5f)
        for ((i, dx, dy) in listOf(Triple(1, -10f, 64f), Triple(2, -15f, 64f), Triple(3, -20f, 64f),
            Triple(4, 10f, 64f), Triple(5, 15f, 64f), Triple(6, 20f, 64f), Triple(7, -40f, 75f), Triple(8, 40f, 75f),
            Triple(9, -12f, 105f), Triple(10, 12f, 105f))) points[i] = at(CX + dx, dy, .98f, .5f)
        points[11] = at(CX - SW / 2, SHOULDER_Y, .99f, 1f)
        points[12] = at(CX + SW / 2, SHOULDER_Y, .99f, 1f)
        points[23] = at(CX - 55, 430f, .25f, .4f)
        points[24] = at(CX + 55, 430f, .25f, .4f)
        return PoseInput(tp, points, if (provideMask) mask(b, camX, camY, sx, sy) else null)
    }

    /** Person segmentation at half resolution, as the pose model would return it. */
    private fun mask(b: Float, camX: Float, camY: Float, sx: Float, sy: Float): PersonMask {
        val mw = W / 2; val mh = H / 2
        val values = FloatArray(mw * mh)
        for (j in 0 until mh) for (i in 0 until mw) {
            val bx = 2 * i + 1 - camX - sx; val by = 2 * j + 1 - camY - sy
            val w = weight(by)
            val qx = bx - b * .2f * (bx - CX) / 90 * w
            val qy = by + b * w
            if (inHead(qx, qy) || qy >= top(qx)) values[j * mw + i] = 1f
        }
        return PersonMask(mw, mh, values)
    }
}
