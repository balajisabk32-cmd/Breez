package local.shakelab.breathing

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * MediaPipe Pose Landmarker (lite, bundled asset, CPU) on its own thread. It receives frames the
 * existing camera analyzer already produced; it never opens a camera. At most one inference is in
 * flight and submissions are throttled to [intervalMs]; frames arriving while busy are skipped.
 *
 * Landmarks are returned normalised (0–1); [latest] scales them to the detector frame size.
 */
class PoseSource(private val context: Context, private val intervalMs: Long = 200) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean()
    private val result = AtomicReference<Normalised?>()
    @Volatile private var closed = false
    @Volatile var inferenceMs = 0f
        private set
    private var lastSubmit = Long.MIN_VALUE
    private var lastTimestamp = Long.MIN_VALUE
    private var model: PoseLandmarker? = null

    private class Normalised(val tMs: Long, val points: FloatArray, val mask: PersonMask?)

    private fun create() = PoseLandmarker.createFromOptions(context,
        PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(.5f)
            .setMinPosePresenceConfidence(.5f)
            .setMinTrackingConfidence(.5f)
            .setOutputSegmentationMasks(true)
            .build())

    /** Call from the analyzer thread with the upright, display-oriented frame and its capture time. */
    fun submit(frame: Bitmap, tMs: Long) {
        if (closed || tMs - lastSubmit < intervalMs || tMs <= lastTimestamp) return
        if (!busy.compareAndSet(false, true)) return
        lastSubmit = tMs
        lastTimestamp = tMs
        val copy = frame.copy(Bitmap.Config.ARGB_8888, false)
        executor.execute {
            try {
                if (closed) return@execute
                val start = System.nanoTime()
                val task = model ?: create().also { model = it }
                val image = BitmapImageBuilder(copy).build()
                val output = try { task.detectForVideo(image, tMs) } finally { image.close() }
                val pose = output.landmarks().firstOrNull()
                if (pose == null) result.set(Normalised(tMs, FloatArray(0), null))
                else {
                    val points = FloatArray(pose.size * 3)
                    pose.forEachIndexed { i, p ->
                        points[3 * i] = p.x(); points[3 * i + 1] = p.y()
                        points[3 * i + 2] = p.visibility().orElse(0f)
                    }
                    val mask = output.segmentationMasks().orElse(null)?.firstOrNull()?.let { m ->
                        val buffer = ByteBufferExtractor.extract(m).order(ByteOrder.nativeOrder()).asFloatBuffer()
                        val w = m.width; val h = m.height
                        // Halve the resolution; the tracker erodes it by half an LK window anyway.
                        val mw = w / 2; val mh = h / 2
                        PersonMask(mw, mh, FloatArray(mw * mh) { k -> buffer.get((k / mw * 2) * w + (k % mw) * 2) })
                    }
                    result.set(Normalised(tMs, points, mask))
                }
                inferenceMs = (System.nanoTime() - start) / 1e6f
            } catch (error: Exception) {
                Log.w("ShakeLab", "Pose inference failed", error)
            } finally {
                copy.recycle()
                busy.set(false)
            }
        }
    }

    /** Latest pose in pixel coordinates of a [width]×[height] frame, or null if none yet. */
    fun latest(width: Int, height: Int): PoseInput? {
        val r = result.get() ?: return null
        val landmarks = List(r.points.size / 3) { i ->
            PoseLandmark(r.points[3 * i] * width, r.points[3 * i + 1] * height, r.points[3 * i + 2])
        }
        return PoseInput(r.tMs, landmarks, r.mask)
    }

    fun clear() = result.set(null)

    override fun close() {
        if (closed) return
        closed = true
        executor.execute { runCatching { model?.close() }; model = null }
        executor.shutdown()
    }

    companion object { const val MODEL = "pose_landmarker_lite.task" }
}
