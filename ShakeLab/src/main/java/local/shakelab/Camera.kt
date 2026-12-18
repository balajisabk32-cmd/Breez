package local.shakelab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

class Camera(private val context: Context, private val onFrame: (Bitmap,Reading)->Unit,
             private val onError: (String)->Unit) : AutoCloseable {
    private val main = ContextCompat.getMainExecutor(context)
    private val executor = Executors.newSingleThreadExecutor()
    private val inference = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean()
    private data class Detection(val epoch:Int,val time:Long,val reading:Reading,val ms:Float)
    private var detectorEpoch=-1
    private var pixels=IntArray(0)
    private val latest = AtomicReference<Detection?>()
    private val selection=AtomicReference<Point?>()
    private var region:RegionMotion?=null
    private var lastReading=Reading()
    private var inferenceMs=0f
    private var lastResult=0L
    private val epoch = AtomicInteger()
    private var current = 0
    private var tracking = Tracking()
    private var provider: ProcessCameraProvider? = null
    private var model: HandLandmarker? = null
    @Volatile private var gpu=true
    private var flow:PalmFlow?=null
    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
    @Volatile private var closed = false
    private var last = 0L
    private var fps = 0f
    private var lastLoggedMs = 0L
    private var lastLoggedCount = -1
    private var lastLoggedState = ""

    fun start(owner: LifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!closed) try {
                val camera = future.get()
                provider = camera
                analysis.setAnalyzer(executor,::process)
                camera.bindToLifecycle(owner,CameraSelector.DEFAULT_FRONT_CAMERA,analysis)
            } catch (error: Exception) {
                onError(error.message ?: "Front camera unavailable")
            }
        },main)
    }
    private fun createModel() = HandLandmarker.createFromOptions(context,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task")
                .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU).build())
            .setMinHandDetectionConfidence(.38f)
            .setMinHandPresenceConfidence(.35f)
            .setMinTrackingConfidence(.4f)
            .setRunningMode(RunningMode.VIDEO).setNumHands(2).build())

    private fun infer(bitmap:Bitmap,t:Long): List<Hand> {
        val task=model ?: createModel().also { model=it }
        val input=BitmapImageBuilder(bitmap.copy(Bitmap.Config.ARGB_8888,false)).build()
        val result=try { task.detectForVideo(input,t) } finally { input.close() }
        return result.landmarks().mapIndexedNotNull { i,points ->
            val category=result.handedness().getOrNull(i)?.firstOrNull() ?: return@mapIndexedNotNull null
            Hand(category.categoryName(),category.score(),
                points.map { p -> Point(p.x()*bitmap.width,p.y()*bitmap.height) })
        }
    }

    // The detector owns one frame at a time. Sampling the palm region does not wait for it.
    private fun submit(bitmap:Bitmap,t:Long,ticket:Int) {
        if (!busy.compareAndSet(false,true)) return
        inference.execute {
            try {
                val start=SystemClock.elapsedRealtimeNanos()
                val hands=try { infer(bitmap,t) } catch (error:RuntimeException) {
                    if (!gpu) throw error
                    Log.w("ShakeLab","GPU unavailable, switching to CPU",error)
                    runCatching { model?.close() }
                    model=null
                    gpu=false
                    infer(bitmap,t)
                }
                if (ticket!=detectorEpoch) {
                    detectorEpoch=ticket
                    tracking=Tracking()
                    flow=null
                }
                val frames=flow?.takeIf { it.width==bitmap.width && it.height==bitmap.height }
                    ?: PalmFlow(bitmap.width,bitmap.height).also { flow=it }
                bitmap.getPixels(frames.pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                val reading=tracking.update(hands,null,t,frames)
                frames.advance()
                latest.set(Detection(ticket,t,reading,(SystemClock.elapsedRealtimeNanos()-start)/1e6f))
            } catch(error:Exception) {
                main.execute { if (!closed) onError(error.message ?: "Hand inference failed") }
            } finally { busy.set(false) }
        }
    }

    private fun process(frame: ImageProxy) {
        frame.use {
            if (closed) return
            val ticket = epoch.get()
            try {
                if (ticket != current) {
                    region=null
                    lastReading=Reading()
                    lastResult=0L
                    inferenceMs=0f
                    current = ticket
                    last = 0L
                }
                val start = SystemClock.elapsedRealtimeNanos()
                val t = frame.imageInfo.timestamp/1_000_000
                val raw = frame.toBitmap()
                val scale = 320f/max(raw.width,raw.height)
                val matrix = Matrix().apply {
                    postRotate(frame.imageInfo.rotationDegrees.toFloat())
                    postScale(-scale,scale)
                }
                val bitmap = Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true)
                raw.recycle()
                val result=latest.getAndSet(null)?.takeIf { it.epoch==ticket && t-it.time in 0..300 }
                submit(bitmap,t,ticket)
                if (pixels.size!=bitmap.width*bitmap.height) pixels=IntArray(bitmap.width*bitmap.height)
                bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                val sampler=region ?: RegionMotion(bitmap.width,bitmap.height).also { region=it }
                if (result!=null) {
                    lastReading=result.reading
                    inferenceMs=result.ms
                    lastResult=t
                } else if (t-lastResult>300) lastReading=Reading(count=lastReading.count,reason="Finding hand")
                selection.getAndSet(null)?.let { sampler.select(it,t) }
                val reading=sampler.update(pixels,t,lastReading,result!=null)
                val end = SystemClock.elapsedRealtimeNanos()
                if (last>0) {
                    val instant = 1e9f/(end-last)
                    fps = if(fps==0f) instant else .8f*fps+.2f*instant
                } else fps=0f
                last=end
                val output = reading.copy(fps=fps,ms=(end-start)/1e6f,inferenceMs=inferenceMs,timestamp=System.currentTimeMillis())
                if (output.timestamp - lastLoggedMs >= 500 || output.count != lastLoggedCount || output.state != lastLoggedState) {
                    val confs = output.hands.joinToString(",") { "${it.side}:${"%.2f".format(Locale.US, it.confidence)}" }.ifEmpty { "none" }
                    Log.i("ShakeLab", String.format(Locale.US,
                        "count=%d state=%s holder=%s hands=%d [%s] fps=%.2f ms=%.2f speed=%.2f hz=%.2f reason=%s delegate=%s inferenceMs=%.2f",
                        output.count, output.state, output.holder ?: "None", output.hands.size, confs,
                        output.fps, output.ms, output.speed, output.hz, output.reason,if(gpu) "GPU" else "CPU",inferenceMs))
                    lastLoggedMs = output.timestamp
                    lastLoggedCount = output.count
                    lastLoggedState = output.state
                }
                main.execute { if (!closed && ticket==epoch.get()) onFrame(bitmap,output) }
            } catch(error: Exception) {
                main.execute { if (!closed) onError(error.message ?: "Frame analysis failed") }
            }
        }
    }
    fun select(point:Point) { selection.set(point) }
    fun reset() {
        selection.set(null)
        epoch.incrementAndGet()
    }
    override fun close() {
        if (closed) return
        closed=true
        analysis.clearAnalyzer()
        provider?.unbind(analysis)
        executor.execute {
            inference.execute { model?.close() }
            inference.shutdown()
        }
        executor.shutdown()
    }
}
