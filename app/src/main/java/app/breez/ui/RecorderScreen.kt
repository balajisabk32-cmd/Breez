package app.breez.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.breez.Prefs
import app.breez.Screen
import app.breez.audio.Beep
import app.breez.audio.Level
import app.breez.audio.Recorder
import app.breez.audio.RecordingName
import app.breez.audio.SAMPLE_RATE
import app.breez.audio.WavWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_TAKE_MS = 15_000

/** Day-1 data collection: records takes named by the shared contract into getExternalFilesDir("recordings"). */
@Composable
fun RecorderScreen(go: (Screen) -> Unit) = Page("Recorder (team)", go) {
    PermissionGate(MIC, "Recorder mode needs the microphone.") { RecorderBody() }
}

@Composable
private fun RecorderBody() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val dir = remember { ctx.getExternalFilesDir("recordings")!!.apply { mkdirs() } }
    val scope = rememberCoroutineScope()
    val recorder = remember { Recorder() }

    var speaker by remember { mutableStateOf(prefs.recSpeaker.toString()) }
    var distance by remember { mutableIntStateOf(prefs.recDistance) }
    var noise by remember { mutableStateOf(prefs.recNoise) }
    var condition by remember { mutableStateOf(prefs.recCondition) }
    var rep by remember { mutableIntStateOf(prefs.recRep) }
    var recording by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    var seconds by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(dir.listFiles { f -> f.extension == "wav" }?.size ?: 0) }

    DisposableEffect(Unit) { onDispose { recorder.stop() } }

    fun persist() {
        prefs.recSpeaker = speaker.toIntOrNull() ?: 1
        prefs.recDistance = distance; prefs.recNoise = noise; prefs.recCondition = condition; prefs.recRep = rep
    }

    OutlinedTextField(
        value = speaker,
        onValueChange = { v -> speaker = v.filter { it.isDigit() }.take(2) },
        label = { Text("Speaker number") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        enabled = !recording,
        singleLine = true,
    )
    Chips("Distance (cm)", RecordingName.DISTANCES.map { it.toString() }, distance.toString(), !recording) { distance = it.toInt() }
    Chips("Noise", RecordingName.NOISES, noise, !recording) { noise = it }
    Chips("Condition", RecordingName.CONDITIONS, condition, !recording) { condition = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { if (rep > 1) rep-- }, enabled = !recording) { Text("−") }
        Text("Rep $rep", modifier = Modifier.padding(top = 12.dp))
        OutlinedButton(onClick = { rep++ }, enabled = !recording) { Text("+") }
    }

    val spk = speaker.toIntOrNull()
    val name = if (spk != null) RecordingName.of(spk, distance, noise, condition, rep) else "enter a speaker number"
    Text("Next file: $name")

    LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth().height(12.dp))
    Text(if (recording) "Recording %.1f s / %d s".format(seconds, MAX_TAKE_MS / 1000) else status)

    Button(
        onClick = {
            if (recording) { recorder.stop(); return@Button }
            if (spk == null) return@Button
            // Never overwrite a take: move to the next free rep.
            while (File(dir, RecordingName.of(spk, distance, noise, condition, rep)).exists()) rep++
            val file = File(dir, RecordingName.of(spk, distance, noise, condition, rep))
            persist()
            recording = true
            scope.launch {
                try {
                    launch { delay(150); Beep.play() } // sync beep lands inside the recording
                    val pcm = recorder.record(MAX_TAKE_MS) { n, db ->
                        level = Level.meter(db); seconds = n / SAMPLE_RATE.toFloat()
                    }
                    withContext(Dispatchers.IO) { WavWriter.write(file, pcm) }
                    status = "Saved ${file.name} (%.1f s)".format(pcm.size / SAMPLE_RATE.toFloat())
                    rep++
                    count++
                    persist()
                } catch (e: Exception) {
                    status = "Error: ${e.message}"
                } finally {
                    recording = false; level = 0f
                }
            }
        },
        enabled = spk != null,
        colors = if (recording) ButtonDefaults.buttonColors(containerColor = BadColor) else ButtonDefaults.buttonColors(),
        modifier = Modifier.fillMaxWidth().height(72.dp),
    ) { Text(if (recording) "Stop" else "Record") }

    Text("$count takes in ${dir.absolutePath}. Copy them off by USB; raw audio never goes in the repo.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(label: String, options: List<String>, selected: String, enabled: Boolean, onPick: (String) -> Unit) {
    Heading(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onPick(o) }, label = { Text(o) }, enabled = enabled) }
    }
}
