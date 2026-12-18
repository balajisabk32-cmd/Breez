package local.shakelab.breathing

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One frame of chest motion after camera-motion compensation and outlier removal. */
data class ChestFrame(
    val tMs: Long,
    val roi: Roi?,
    /** Mean vertical chest displacement since the previous frame, mSW, up positive. */
    val dy: Float,
    val noiseSigma: Float,
    val points: Int,
    val backgroundPoints: Int,
    val cameraCompensated: Boolean,
    val cameraSpeed: Float,
    val bodySpeedX: Float,
    val bodySpeedY: Float,
    val luma: Float,
    val contrast: Float,
    val occluded: Float,
    val rejected: Float,
    val poseFresh: Boolean,
    val poseVisibility: Float,
    /** Time since the last usable pose, or Long.MAX_VALUE if none yet. */
    val poseAgeMs: Long,
    /** The ROI was (re)created from a pose after being absent or after a large body jump. */
    val reacquired: Boolean,
    /** Displacement was measured (two consecutive frames with a ROI and enough points). */
    val measured: Boolean,
    val shoulderWidth: Float,
)

/**
 * Pyramidal Lucas-Kanade tracking of corner features inside the pose-derived chest ROI.
 *
 * - Camera motion: a RANSAC similarity transform fitted to background features outside the person
 *   is removed from every chest feature.
 * - Pose jitter: landmarks only place the ROI. The ROI is re-anchored only when the smoothed pose
 *   moves beyond a deadband; the waveform itself comes from optical flow, never from landmarks.
 * - Hands and inhaler: features inside (inflated) hand/inhaler/face boxes are never seeded and are
 *   dropped when a box moves over them. Flow outliers (e.g. an undetected hand) are rejected by MAD.
 * - Re-acquisition: the ROI follows the flow for [BreathingConfig.holdWithoutPoseMs] without a
 *   pose, then is dropped until the pose returns.
 */
class ChestTracker(private val cfg: BreathingConfig = BreathingConfig()) : AutoCloseable {
    private var previous = Mat()
    private var hasPrevious = false
    private var chest = FloatArray(0)
    private var background = FloatArray(0)
    private var roi: Roi? = null
    private var person: Roi? = null
    private var face: Roi? = null
    private var shoulderWidth = 0f
    private var poseCenterX = 0f
    private var poseCenterY = 0f
    private var poseWidth = 0f
    private var lastPoseUsed = Long.MIN_VALUE
    private var lastPoseOk = Long.MIN_VALUE
    private var poseVisibility = 0f
    private var lastSeed = Long.MIN_VALUE
    private var personMask: BooleanArray? = null
    private var maskW = 0
    private var maskH = 0
    private var maskShiftX = 0f
    private var maskShiftY = 0f
    private var seedBytes = ByteArray(0)
    private var lastT = Long.MIN_VALUE
    private var cameraSpeed = 0f
    private var bodySpeedX = 0f
    private var bodySpeedY = 0f

    private val pointsA = MatOfPoint2f()
    private val pointsB = MatOfPoint2f()
    private val pointsC = MatOfPoint2f()
    private val status = MatOfByte()
    private val statusBack = MatOfByte()
    private val error = MatOfFloat()
    private val mask = Mat()
    private val corners = MatOfPoint()
    private val inliers = Mat()
    private val mean = MatOfDouble()
    private val std = MatOfDouble()
    private val criteria = TermCriteria(TermCriteria.COUNT + TermCriteria.EPS, 20, .01)

    fun reset() {
        hasPrevious = false
        chest = FloatArray(0)
        background = FloatArray(0)
        roi = null; person = null; face = null
        personMask = null
        shoulderWidth = 0f
        lastPoseUsed = Long.MIN_VALUE
        lastPoseOk = Long.MIN_VALUE
        lastSeed = Long.MIN_VALUE
        lastT = Long.MIN_VALUE
        cameraSpeed = 0f; bodySpeedX = 0f; bodySpeedY = 0f
    }

    /**
     * [gray] is an 8-bit single-channel frame. [exclusions] are hand / inhaler boxes in the same
     * pixel space; they are inflated by [BreathingConfig.exclusionInflate].
     */
    fun update(gray: Mat, tMs: Long, pose: PoseInput?, exclusions: List<Roi>): ChestFrame {
        val w = gray.cols()
        val h = gray.rows()
        val dt = if (lastT == Long.MIN_VALUE) 0f else (tMs - lastT).coerceAtLeast(1) / 1000f
        lastT = tMs
        val blocked = exclusions.map { it.inflate(cfg.exclusionInflate) }

        var reacquired = false
        val fresh = pose != null && pose.landmarks.isNotEmpty() && tMs - pose.tMs in 0..cfg.poseFreshMs
        if (pose != null && pose.tMs != lastPoseUsed && tMs - pose.tMs in 0..cfg.poseFreshMs) {
            lastPoseUsed = pose.tMs
            val g = ChestGeometry.fromPose(pose, w, h, cfg)
            if (g != null) {
                lastPoseOk = tMs
                pose.mask?.let { m ->
                    // Erode by half an LK window so tracked patches stay inside the person.
                    val radius = kotlin.math.ceil(cfg.lkWindow / 2.0 * m.width / w).toInt()
                    personMask = m.eroded(radius)
                    maskW = m.width; maskH = m.height
                    maskShiftX = 0f; maskShiftY = 0f
                } ?: run { personMask = null }
                poseVisibility = g.visibility
                val current = roi
                if (current == null) {
                    anchor(g)
                    reacquired = true
                } else {
                    // Exponential smoothing of the pose ROI suppresses landmark jitter.
                    poseCenterX += .3f * (g.roi.cx - poseCenterX)
                    poseCenterY += .3f * (g.roi.cy - poseCenterY)
                    poseWidth += .3f * (g.roi.width - poseWidth)
                    shoulderWidth += .2f * (g.shoulderWidth - shoulderWidth)
                    val rawShift = g.roi.centerDistance(current) / shoulderWidth
                    val shift = kotlin.math.hypot(poseCenterX - current.cx, poseCenterY - current.cy) / shoulderWidth
                    val size = poseWidth / current.width.coerceAtLeast(1f)
                    if (rawShift > cfg.roiResetShift && shift > cfg.roiResetShift * .5f) {
                        anchor(g)
                        reacquired = true
                    } else if (shift > cfg.roiReanchorShift || size !in .8f..1.25f) {
                        val keepWidth = shoulderWidth
                        anchor(g, smoothed = true)
                        shoulderWidth = keepWidth
                    }
                    face = g.face
                    person = g.person
                }
            }
        }
        if (roi != null && tMs - lastPoseOk > cfg.holdWithoutPoseMs) {
            roi = null
            chest = FloatArray(0)
        }

        val current = roi
        var dy = 0f
        var sigma = Float.NaN
        var measured = false
        var rejected = 0f
        var compensated = false
        var occluded = 0f
        var luma = 0f
        var contrast = 0f
        val sw = shoulderWidth.coerceAtLeast(1f)

        if (current != null) {
            val rect = rect(current, w, h)
            val view = gray.submat(rect)
            Core.meanStdDev(view, mean, std)
            view.release()
            luma = mean.toArray()[0].toFloat()
            contrast = std.toArray()[0].toFloat()
            occluded = occlusion(current, blocked + listOfNotNull(face))
        }

        if (hasPrevious && previous.cols() == w && previous.rows() == h) {
            // Camera motion from background features.
            var transform: DoubleArray? = null
            if (background.size >= 2 * cfg.minBackgroundInliers) {
                val (from, to) = track(gray, background)
                if (from.size >= 2 * cfg.minBackgroundInliers) {
                    transform = similarity(from, to)
                    background = to
                } else background = FloatArray(0)
            }
            compensated = transform != null
            val m = transform ?: doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
            if (current != null && dt > 0) {
                val cx = current.cx.toDouble(); val cy = current.cy.toDouble()
                val camX = (m[0] * cx + m[1] * cy + m[2] - cx).toFloat()
                val camY = (m[3] * cx + m[4] * cy + m[5] - cy).toFloat()
                cameraSpeed = ema(cameraSpeed, kotlin.math.hypot(camX, camY) / sw * 1000 / dt, dt)
            }
            if (current != null && chest.size >= 2 * cfg.minChestPoints) {
                val (from, to) = track(gray, chest)
                val n = from.size / 2
                val rx = FloatArray(n); val ry = FloatArray(n)
                val tx = FloatArray(n); val ty = FloatArray(n)
                for (i in 0 until n) {
                    val x = from[2 * i].toDouble(); val y = from[2 * i + 1].toDouble()
                    rx[i] = to[2 * i] - (m[0] * x + m[1] * y + m[2]).toFloat()
                    ry[i] = to[2 * i + 1] - (m[3] * x + m[4] * y + m[5]).toFloat()
                    tx[i] = to[2 * i] - from[2 * i]; ty[i] = to[2 * i + 1] - from[2 * i + 1]
                }
                val keep = BooleanArray(n) { i ->
                    val x = to[2 * i]; val y = to[2 * i + 1]
                    blocked.none { it.contains(x, y) } && face?.contains(x, y) != true
                }
                val mx = median(rx, keep); val my = median(ry, keep)
                val madX = mad(rx, keep, mx); val madY = mad(ry, keep, my)
                val limX = max(4 * 1.4826f * madX, .5f); val limY = max(4 * 1.4826f * madY, .5f)
                var sum = 0.0; var sumX = 0.0; var kept = 0
                for (i in 0 until n) {
                    if (keep[i] && abs(rx[i] - mx) <= limX && abs(ry[i] - my) <= limY) {
                        sum += ry[i]; sumX += rx[i]; kept++
                    } else keep[i] = false
                }
                rejected = 1f - kept / max(1f, n.toFloat())
                val lost = chest.size / 2 - kept
                rejected = max(rejected, lost / max(1f, chest.size / 2f))
                if (kept >= cfg.minChestPoints) {
                    val meanY = (sum / kept).toFloat()
                    val meanX = (sumX / kept).toFloat()
                    dy = -meanY / sw * 1000
                    sigma = 1.4826f * madY / sqrt(kept.toFloat()) / sw * 1000
                    measured = true
                    if (dt > 0) {
                        bodySpeedX = ema(bodySpeedX, abs(meanX) / sw * 1000 / dt, dt)
                        bodySpeedY = ema(bodySpeedY, abs(meanY) / sw * 1000 / dt, dt)
                    }
                }
                val next = FloatArray(2 * kept)
                var j = 0
                for (i in 0 until n) if (keep[i]) { next[j++] = to[2 * i]; next[j++] = to[2 * i + 1] }
                chest = next
                // The ROI follows the body (camera + body motion) between pose updates.
                if (n > 0) {
                    val fx = median(tx, keep); val fy = median(ty, keep)
                    if (fx.isFinite() && fy.isFinite()) {
                        roi = current.translate(fx, fy)
                        maskShiftX += fx; maskShiftY += fy
                        face = face?.translate(fx, fy)
                        person = person?.translate(fx, fy)
                    }
                }
            } else if (current != null) chest = FloatArray(0)
        }

        // Seed or refresh features.
        val active = roi
        if (active != null && (chest.size / 2 < max(2 * cfg.minChestPoints, cfg.maxChestPoints / 2) ||
                    tMs - lastSeed >= cfg.reseedMs)) {
            chest = seed(gray, listOf(active), blocked + listOfNotNull(face), cfg.maxChestPoints,
                max(3.0, sw * .025), inside = true)
            lastSeed = tMs
        }
        if (background.size / 2 < cfg.maxBackgroundPoints / 2 && person != null) {
            background = seed(gray, listOf(person!!.inflate(.1f)), blocked, cfg.maxBackgroundPoints,
                max(6.0, sw * .05), inside = false)
        }
        gray.copyTo(previous)
        hasPrevious = true

        return ChestFrame(tMs, roi, dy, sigma, chest.size / 2, background.size / 2, compensated,
            cameraSpeed, bodySpeedX, bodySpeedY, luma, contrast, occluded, rejected, fresh,
            poseVisibility, if (lastPoseOk == Long.MIN_VALUE) Long.MAX_VALUE else tMs - lastPoseOk,
            reacquired, measured, shoulderWidth)
    }

    private fun anchor(g: ChestGeometry, smoothed: Boolean = false) {
        roi = if (smoothed) Roi(poseCenterX - poseWidth / 2, g.roi.top + (poseCenterY - g.roi.cy),
            poseCenterX + poseWidth / 2, g.roi.bottom + (poseCenterY - g.roi.cy)) else g.roi
        if (!smoothed) {
            poseCenterX = g.roi.cx; poseCenterY = g.roi.cy; poseWidth = g.roi.width
            shoulderWidth = g.shoulderWidth
        }
        person = g.person
        face = g.face
        // A smoothed re-anchor keeps the old points for this frame's flow and reseeds afterwards.
        if (!smoothed) chest = FloatArray(0)
        lastSeed = Long.MIN_VALUE
    }

    private fun ema(old: Float, value: Float, dt: Float): Float {
        val a = 1 - exp(-dt / .3f)
        return old + a * (value - old)
    }

    /** Forward-backward LK. Returns surviving (from, to) pairs as flat x,y arrays. */
    private fun track(gray: Mat, points: FloatArray): Pair<FloatArray, FloatArray> {
        val n = points.size / 2
        pointsA.alloc(n); pointsA.put(0, 0, points)
        val win = Size(cfg.lkWindow.toDouble(), cfg.lkWindow.toDouble())
        Video.calcOpticalFlowPyrLK(previous, gray, pointsA, pointsB, status, error, win, cfg.lkLevels, criteria)
        Video.calcOpticalFlowPyrLK(gray, previous, pointsB, pointsC, statusBack, error, win, cfg.lkLevels, criteria)
        val next = FloatArray(2 * n); pointsB.get(0, 0, next)
        val back = FloatArray(2 * n); pointsC.get(0, 0, back)
        val ok = ByteArray(n); status.get(0, 0, ok)
        val okBack = ByteArray(n); statusBack.get(0, 0, okBack)
        val w = gray.cols(); val h = gray.rows()
        val from = ArrayList<Float>(2 * n); val to = ArrayList<Float>(2 * n)
        val limit = cfg.forwardBackwardMaxPx * cfg.forwardBackwardMaxPx
        for (i in 0 until n) {
            if (ok[i].toInt() == 0 || okBack[i].toInt() == 0) continue
            val ex = back[2 * i] - points[2 * i]; val ey = back[2 * i + 1] - points[2 * i + 1]
            val x = next[2 * i]; val y = next[2 * i + 1]
            if (ex * ex + ey * ey > limit || x < 1 || y < 1 || x > w - 2 || y > h - 2) continue
            from += points[2 * i]; from += points[2 * i + 1]
            to += x; to += y
        }
        return from.toFloatArray() to to.toFloatArray()
    }

    /** RANSAC partial affine (rotation, uniform scale, translation). Null if unreliable. */
    private fun similarity(from: FloatArray, to: FloatArray): DoubleArray? {
        val n = from.size / 2
        pointsA.alloc(n); pointsA.put(0, 0, from)
        pointsB.alloc(n); pointsB.put(0, 0, to)
        val m = Calib3d.estimateAffinePartial2D(pointsA, pointsB, inliers, Calib3d.RANSAC, 1.0)
        try {
            if (m.empty()) return null
            val inlierCount = Core.countNonZero(inliers)
            if (inlierCount < cfg.minBackgroundInliers || inlierCount < .5 * n) return null
            val out = DoubleArray(6)
            m.get(0, 0, out)
            return out
        } finally { m.release() }
    }

    private fun seed(gray: Mat, include: List<Roi>, exclude: List<Roi>, max: Int, minDistance: Double,
                     inside: Boolean): FloatArray {
        val w = gray.cols(); val h = gray.rows()
        if (mask.rows() != h || mask.cols() != w) mask.create(h, w, CvType.CV_8UC1)
        val person = personMask
        if (inside && person != null) {
            if (seedBytes.size != w * h) seedBytes = ByteArray(w * h)
            seedBytes.fill(0)
            for (r in include) {
                val box = rect(r, w, h)
                for (y in box.y until box.y + box.height) {
                    val my = ((y - maskShiftY) * maskH / h).toInt()
                    if (my !in 0 until maskH) continue
                    for (x in box.x until box.x + box.width) {
                        val mx = ((x - maskShiftX) * maskW / w).toInt()
                        if (mx in 0 until maskW && person[my * maskW + mx]) seedBytes[y * w + x] = -1
                    }
                }
            }
            mask.put(0, 0, seedBytes)
        } else if (inside) {
            mask.setTo(Scalar(0.0))
            include.forEach { fill(rect(it, w, h), 255.0) }
        } else {
            mask.setTo(Scalar(255.0))
            include.forEach { r -> if (r.intersects(frame(w, h))) fill(rect(r, w, h), 0.0) }
        }
        exclude.forEach { r -> if (r.intersects(frame(w, h))) fill(rect(r, w, h), 0.0) }
        Imgproc.goodFeaturesToTrack(gray, corners, max, .005, minDistance, mask, 5, false, .04)
        if (corners.empty()) return FloatArray(0)
        val raw = IntArray(corners.rows() * 2)
        corners.get(0, 0, raw)
        return FloatArray(raw.size) { raw[it].toFloat() }
    }

    private fun frame(w: Int, h: Int) = Roi(0f, 0f, w.toFloat(), h.toFloat())

    private fun fill(r: Rect, value: Double) {
        val view = mask.submat(r)
        view.setTo(Scalar(value))
        view.release()
    }

    private fun rect(r: Roi, w: Int, h: Int): Rect {
        val x0 = r.left.toInt().coerceIn(0, w - 1); val y0 = r.top.toInt().coerceIn(0, h - 1)
        val x1 = r.right.toInt().coerceIn(x0 + 1, w); val y1 = r.bottom.toInt().coerceIn(y0 + 1, h)
        return Rect(x0, y0, x1 - x0, y1 - y0)
    }

    /** Fraction of the ROI covered by the given boxes, sampled on a 16×16 grid. */
    private fun occlusion(r: Roi, boxes: List<Roi>): Float {
        if (boxes.isEmpty()) return 0f
        var hit = 0
        for (j in 0 until 16) for (i in 0 until 16) {
            val x = r.left + (i + .5f) * r.width / 16; val y = r.top + (j + .5f) * r.height / 16
            if (boxes.any { it.contains(x, y) }) hit++
        }
        return hit / 256f
    }

    private fun median(v: FloatArray, keep: BooleanArray): Float {
        val s = v.filterIndexed { i, _ -> keep[i] }.sorted()
        if (s.isEmpty()) return Float.NaN
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    private fun mad(v: FloatArray, keep: BooleanArray, center: Float): Float {
        val d = FloatArray(v.size) { abs(v[it] - center) }
        return median(d, keep).takeIf { it.isFinite() } ?: 0f
    }

    override fun close() {
        listOf(previous, pointsA, pointsB, pointsC, status, statusBack, error, mask, corners, inliers, mean, std)
            .forEach { it.release() }
    }
}
