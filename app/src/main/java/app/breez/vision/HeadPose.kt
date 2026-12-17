package app.breez.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Front-camera head pitch with MediaPipe Face Landmarker (LIVE_STREAM, transformation matrix on).
 * Frames are throttled to ~12 fps. Results collect in [samples] with elapsedRealtime timestamps.
 * Create while a Calibrate or Check screen is visible and [close] when it leaves.
 */
class HeadPose(context: Context) : AutoCloseable {
    val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val samples = mutableListOf<PitchSample>()
    @Volatile private var lastSubmitMs = 0L
    @Volatile var latest: PitchSample? = null
        private set

    private val landmarker: FaceLandmarker = FaceLandmarker.createFromOptions(
        context,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result: FaceLandmarkerResult, _ -> onResult(result) }
            .setErrorListener { e -> Log.w(TAG, "Face Landmarker error", e) }
            .build()
    )

    /** CameraX analyzer. Runs on [executor]. */
    fun analyze(image: ImageProxy) {
        image.use {
            val now = SystemClock.elapsedRealtime()
            if (now - lastSubmitMs < FRAME_GAP_MS) return
            lastSubmitMs = now
            val bmp = it.toBitmap().rotated(it.imageInfo.rotationDegrees)
            runCatching { landmarker.detectAsync(BitmapImageBuilder(bmp).build(), now) }
                .onFailure { e -> Log.w(TAG, "detectAsync failed", e) }
        }
    }

    private fun onResult(result: FaceLandmarkerResult) {
        val m = result.facialTransformationMatrixes().orElse(null)?.firstOrNull()
        val s = PitchSample(result.timestampMs(), m?.let { Pitch.fromMatrix(it) })
        latest = s
        synchronized(samples) { samples += s }
    }

    fun between(fromMs: Long, toMs: Long): List<PitchSample> =
        synchronized(samples) { samples.filter { it.tMs in fromMs..toMs } }

    fun clear() = synchronized(samples) { samples.clear() }

    override fun close() {
        executor.shutdown()
        runCatching { landmarker.close() }
    }

    private fun Bitmap.rotated(deg: Int): Bitmap =
        if (deg == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(deg.toFloat()) }, true)

    companion object {
        private const val TAG = "HeadPose"
        private const val MODEL = "face_landmarker.task"
        private const val FRAME_GAP_MS = 80L // ~12 fps
    }
}
