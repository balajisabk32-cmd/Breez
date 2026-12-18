package local.shakelab

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Paint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import local.shakelab.breathing.BreathPhase
import local.shakelab.breathing.BreathingObservation

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { Lab() } } }
    }
}
private fun Float.f() = "%.2f".format(Locale.US,this)
private fun Reading.confidence(side:String) = hands.firstOrNull { it.side==side }?.confidence?.f() ?: "—"

@Composable
private fun Lab() {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    var camera by remember { mutableStateOf<Camera?>(null) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var reading by remember { mutableStateOf(Reading()) }
    val logs=remember { mutableStateListOf<String>() }
    val clock=remember { SimpleDateFormat("HH:mm:ss.SSS",Locale.US) }
    var logged by remember { mutableLongStateOf(0L) }
    var breathingOn by remember { mutableStateOf(false) }
    fun stop(message:String) {
        camera?.close()
        camera=null
        image=null
        reading=Reading(count=reading.count,reason=message)
    }
    fun reset() {
        camera?.reset()
        reading=Reading(reason=if(camera==null) "Camera stopped" else "Searching for hands")
        logs.clear()
        logged=0L
        image=null
    }
    fun start() {
        if(camera!=null) return
        reset()
        reading=Reading(reason="Starting front camera…")
        val session=Camera(context,{ bitmap, next ->
            image=bitmap
            if(next.timestamp-logged>=500 || next.count!=reading.count || next.reason!=reading.reason) {
                val detected=next.hands.joinToString { it.side }.ifEmpty { "None" }
                val stamp=clock.format(Date(next.timestamp))
                logs.add(0,"$stamp · $detected · SVM ${next.device?.score?.f() ?: "—"} · ${next.holder ?: "None"} ${next.association.f()}\n"+
                    "${next.speed.f()} palms/s · ${next.hz.f()} Hz · ${next.reason}")
                if(logs.size>100) logs.removeAt(logs.lastIndex)
                logged=next.timestamp
            }
            reading=next
        },{ stop(it) })
        session.breathingEnabled=breathingOn
        camera=session
        session.start(owner)
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it) start() else stop("Camera permission required. Allow Camera in Settings → Apps → Shake Lab.")
    }
    DisposableEffect(owner) { onDispose { camera?.close() } }
    val r=reading
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Shake Lab",style=MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Button(onClick={
                if(context.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) start()
                else permission.launch(Manifest.permission.CAMERA)
            },enabled=camera==null,contentPadding=PaddingValues(10.dp)) { Text("Start Camera") }
            OutlinedButton(onClick={stop("Camera stopped")},enabled=camera!=null,contentPadding=PaddingValues(10.dp)) { Text("Stop Camera") }
            TextButton(onClick={reset()}) { Text("Reset") }
        }
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked=breathingOn,onCheckedChange={ breathingOn=it; camera?.breathingEnabled=it })
            Spacer(Modifier.width(8.dp))
            Text("Breathing (camera, experimental)")
        }
        Preview(image,r) { camera?.select(it) }
        if(breathingOn) Breathing(r.breathing,camera?.breathingStatus,camera?.poseInferenceMs ?: 0f)
        if(camera!=null) Text("If tracking misses your fist, tap it once and shake comfortably.",
            style=MaterialTheme.typography.bodySmall)
        Text("${r.count} shakes · ${r.state}",style=MaterialTheme.typography.titleLarge)
        Text(r.reason,color=if(camera!=null && r.holder==null) Color(0xffac3900) else Color(0xff086246))
        Text("${r.fps.f()} FPS  ·  ${r.ms.f()} ms/frame  ·  ${r.hands.size} hands")
        Text("Left ${r.confidence("Left")}   Right ${r.confidence("Right")}   Holder ${r.holder ?: "None"}")
        Text("Hand inference ${r.inferenceMs.f()} ms · Empty-hand test")
        Text("Test log", style=MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().height(220.dp)) {
            items(logs) { line ->
                Text(line,style=MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical=5.dp))
            }
        }
    }
}

@Composable
private fun Preview(bitmap:Bitmap?, r:Reading, select:(Point)->Unit) {
    val paint=remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=android.graphics.Color.WHITE
        setShadowLayer(4f,1f,1f,android.graphics.Color.BLACK)
    } }
    Canvas(Modifier.fillMaxWidth().height(290.dp).background(Color(0xff12242b))
        .pointerInput(bitmap?.width,bitmap?.height) {
            if(bitmap==null) return@pointerInput
            detectTapGestures { tap ->
                val scale=minOf(size.width.toFloat()/bitmap.width,size.height.toFloat()/bitmap.height)
                val x=(tap.x-size.width/2f)/scale+bitmap.width/2f
                val y=(tap.y-size.height/2f)/scale+bitmap.height/2f
                if(x in 0f..bitmap.width.toFloat() && y in 0f..bitmap.height.toFloat()) select(Point(x,y))
            }
        }) {
        if(bitmap==null) return@Canvas
        val scale=minOf(size.width/bitmap.width,size.height/bitmap.height)
        val w=(bitmap.width*scale).toInt()
        val h=(bitmap.height*scale).toInt()
        val origin=androidx.compose.ui.unit.IntOffset((size.width.toInt()-w)/2,(size.height.toInt()-h)/2)
        drawImage(bitmap.asImageBitmap(),dstOffset=origin,dstSize=IntSize(w,h))
        fun at(x:Float,y:Float)=Offset(origin.x+x*scale,origin.y+y*scale)
        fun outline(b:Box,color:Color,label:String) {
            val p=at(b.left,b.top)
            drawRect(color,p,Size((b.right-b.left)*scale,(b.bottom-b.top)*scale),style=Stroke(2.dp.toPx()))
            paint.textSize=13.dp.toPx()
            drawContext.canvas.nativeCanvas.drawText(label,p.x.coerceIn(0f,size.width*.56f),
                (p.y-5).coerceAtLeast(paint.textSize),paint)
        }
        for(hand in r.hands) {
            val active=hand.side==r.holder
            val color=if(active) Color.Green else Color.Cyan
            val arrow=when {
                !active -> ""
                r.speed>.2 -> "↓"
                r.speed<-.2 -> "↑"
                else -> "•"
            }
            outline(hand.bounds,color,"${hand.side} ${hand.confidence.f()} "+if(active) "HOLD $arrow" else "")
            hand.points.forEach { drawCircle(color,2.dp.toPx(),at(it.x,it.y)) }
        }
        r.regionBox?.let { outline(it,Color.Yellow,"Motion") }
        r.breathing?.let { b ->
            val roi=b.roi ?: return@let
            val k=bitmap.width.toFloat()/b.frameWidth
            outline(Box(roi.left*k,roi.top*k,roi.right*k,roi.bottom*k),Color.Magenta,"Chest · ${b.phase.label}")
        }
    }
}

private fun BreathPhase.color() = when(this) {
    BreathPhase.INHALATION -> Color(0xff0b7a3e)
    BreathPhase.EXHALATION -> Color(0xff1f5fbf)
    BreathPhase.PAUSE, BreathPhase.NO_MOVEMENT -> Color(0xff6b6b6b)
    BreathPhase.UNCERTAIN, BreathPhase.ACQUIRING -> Color(0xffac3900)
}

@Composable
private fun Breathing(b:BreathingObservation?,error:String?,poseMs:Float) {
    if(error!=null) { Text("Breathing unavailable: $error",color=Color(0xffac3900)); return }
    if(b==null) { Text("Breathing: waiting for frames…"); return }
    Text(b.phase.label,style=MaterialTheme.typography.titleLarge,color=b.phase.color())
    if(b.reason.isNotEmpty()) Text(b.reason,style=MaterialTheme.typography.bodySmall)
    Text("${b.breathCount} breaths · ${b.breathsPerMinute?.let { "%.1f".format(Locale.US,it) } ?: "—"} /min "+
        "(${b.cyclesInWindow} cycles in window) · signal quality ${(b.confidence*100).toInt()}%")
    Waveform(b)
    Text("Chest points ${b.trackedPoints} · background ${b.backgroundPoints} · ${b.processingMs.f()} ms · pose ${poseMs.f()} ms · "+
        "threshold ${b.amplitudeThreshold.f()} / noise ${b.noiseAmplitude.f()} mSW",style=MaterialTheme.typography.bodySmall)
    Text("Quality is a tracking heuristic, not a probability. No detectable movement is not a confirmed breath-hold.",
        style=MaterialTheme.typography.bodySmall)
}

@Composable
private fun Waveform(b:BreathingObservation) {
    val color=b.phase.color()
    Canvas(Modifier.fillMaxWidth().height(110.dp).background(Color(0xfff1f4f4))) {
        val values=b.waveform
        val finite=values.filter { it.isFinite() }
        val scale=maxOf(finite.maxOfOrNull { kotlin.math.abs(it) } ?: 0f,2*b.amplitudeThreshold,1f)
        val mid=size.height/2
        drawLine(Color.LightGray,Offset(0f,mid),Offset(size.width,mid))
        val step=size.width/(values.size-1).coerceAtLeast(1)
        var previous:Offset?=null
        values.forEachIndexed { i,v ->
            if(!v.isFinite()) {
                drawRect(Color(0x22ac3900),Offset(i*step,0f),Size(step+1,size.height))
                previous=null
                return@forEachIndexed
            }
            val p=Offset(i*step,mid-v/scale*(size.height*.45f))
            previous?.let { drawLine(color,it,p,strokeWidth=2.dp.toPx()) }
            previous=p
        }
    }
    Text("Chest waveform, last ${b.waveform.size/b.sampleRateHz.toInt()} s (up = chest rising). Shaded: unreliable.",
        style=MaterialTheme.typography.bodySmall)
}
