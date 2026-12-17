package app.breez.ui

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.breez.Prefs
import app.breez.Screen
import app.breez.audio.DetectorResult
import app.breez.audio.InhalerDetector
import app.breez.audio.WavReader
import app.breez.score.Rules
import app.breez.score.Score
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class ReplayOutput(val name: String, val seconds: Float, val det: DetectorResult, val detectorMs: Long, val score: Score)

/** Replay harness: run the detector on a stored WAV and list its events (no camera, so step 4 is unknown). */
@Composable
fun ReplayScreen(go: (Screen) -> Unit) = Page("Replay a WAV", go) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { ctx.getExternalFilesDir("recordings")!!.apply { mkdirs() } }
    val files = remember { dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedBy { it.name } }
    var out by remember { mutableStateOf<ReplayOutput?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun run(name: String, load: () -> ByteArray) {
        error = null
        scope.launch {
            try {
                out = withContext(Dispatchers.Default) {
                    val wav = WavReader.read(load())
                    val t0 = SystemClock.elapsedRealtime()
                    val det = InhalerDetector.detect(wav.pcm, wav.sampleRate)
                    val ms = SystemClock.elapsedRealtime() - t0
                    ReplayOutput(name, wav.pcm.size / wav.sampleRate.toFloat(), det, ms, Rules.score(det, null, Prefs(ctx).calibration))
                }
            } catch (e: Exception) {
                error = "Could not read $name: ${e.message}"
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run(uri.lastPathSegment ?: "file") { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
    }

    StubBanner()
    OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("Pick a WAV from the phone…") }
    error?.let { Text(it, color = BadColor) }

    out?.let { o ->
        Heading("${o.name} (%.1f s)".format(o.seconds))
        Text("Detector: ${o.detectorMs} ms · noise floor %.1f dB · breath heard: ${o.det.breathHeard}".format(o.det.noiseFloorDb))
        if (o.det.events.isEmpty()) Text("No events.")
        o.det.events.sortedBy { it.tMs }.forEach { e -> Text("%-13s %6d ms   conf %.2f".format(e.type, e.tMs, e.conf)) }
        StepRows(o.score)
        HorizontalDivider()
    }

    Heading("Recordings on this phone (${files.size})")
    if (files.isEmpty()) Text("None yet. Record in Recorder mode, or adb push WAVs to ${dir.absolutePath}")
    files.forEach { f ->
        Text(f.name, modifier = Modifier.fillMaxWidth().clickable { run(f.name) { f.readBytes() } }.padding(vertical = 8.dp))
    }
}
