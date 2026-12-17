package app.breez.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.breez.Screen
import app.breez.audio.InhalerDetector
import app.breez.vision.HeadPose

val MIC = arrayOf(Manifest.permission.RECORD_AUDIO)
val MIC_AND_CAMERA = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)

val OkColor = Color(0xFF2E7D32)
val BadColor = Color(0xFFC0392B)
val UnknownColor = Color(0xFF8A8A8A)

/** Screen frame: title row with a back button, then a scrolling column. */
@Composable
fun Page(title: String, go: (Screen) -> Unit, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { go(Screen.Home) }) { Text("‹ Home") }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(8.dp))
        val m = if (scroll) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
        Column(m, verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Shown on every result while the detector is the stub, so nobody demos fake numbers by mistake. */
@Composable
fun StubBanner() {
    if (!InhalerDetector.IS_STUB) return
    Text(
        "Test detector (stub): audio results are fixed, not measured.",
        color = Color.White,
        modifier = Modifier.fillMaxWidth().background(BadColor).padding(8.dp),
    )
}

/** Asks for [perms] and shows [content] once all are granted. Re-checks on resume (settings screen). */
@Composable
fun PermissionGate(perms: Array<String>, why: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    fun granted() = perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    var ok by remember { mutableStateOf(granted()) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ok = granted(); asked = true
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ok = granted() }
    LaunchedEffect(Unit) { if (!ok) launcher.launch(perms) }
    if (ok) {
        content()
    } else {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(why)
            Button(onClick = { launcher.launch(perms) }) { Text("Allow") }
            if (asked) {
                OutlinedButton(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                    )
                }) { Text("Open app settings") }
            }
        }
    }
}

/**
 * Front camera preview with a face circle, feeding [headPose]. The camera is bound while this is
 * on screen and released as soon as it leaves the composition.
 */
@Composable
fun FrontCamera(headPose: HeadPose, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner, headPose) {
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (disposed) return@addListener
            val p = future.get().also { provider = it }
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also { it.setAnalyzer(headPose.executor, headPose::analyze) }
            p.unbindAll()
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }
    Box(modifier) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Color.White.copy(alpha = 0.8f),
                radius = size.minDimension * 0.38f,
                center = Offset(size.width / 2, size.height / 2),
                style = Stroke(width = 3.dp.toPx()),
            )
        }
    }
}

/** Rolling level bars (0..1), newest on the right. */
@Composable
fun Waveform(levels: List<Float>, modifier: Modifier = Modifier.fillMaxWidth().height(64.dp)) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        if (levels.isEmpty()) return@Canvas
        val w = size.width / WAVE_BARS
        levels.takeLast(WAVE_BARS).forEachIndexed { i, v ->
            val h = (v.coerceIn(0.02f, 1f)) * size.height
            drawRect(color, topLeft = Offset(i * w, (size.height - h) / 2), size = androidx.compose.ui.geometry.Size(w * 0.7f, h))
        }
    }
}

const val WAVE_BARS = 100

@Composable
fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
