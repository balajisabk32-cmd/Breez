package app.breez.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import app.breez.audio.InhalerDetector
import app.breez.audio.Level
import app.breez.audio.Recorder
import app.breez.audio.SAMPLE_RATE
import app.breez.check.CheckRecord
import app.breez.check.CheckStore
import app.breez.perf.PerfLog
import app.breez.score.Fix
import app.breez.score.Rules
import app.breez.speech.FixSpeaker
import app.breez.vision.HeadPose
import app.breez.vision.Pitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val COUNTDOWN_MS = 3000
private const val WINDOW_MS = 10_000
/** Step 4 is unknown (not failed) if the face was missing in more than half the frames. */
private const val MIN_FACE_FRACTION = 0.5f

private sealed interface Phase {
    data object Ready : Phase
    data object Listening : Phase
    data object Analysing : Phase
    data class Done(val rec: CheckRecord) : Phase
    data class Failed(val message: String) : Phase
}

@Composable
fun CheckScreen(go: (Screen) -> Unit) = Page("Check my puff", go) {
    PermissionGate(MIC_AND_CAMERA, "The check listens to your inhaler and breath and watches your head angle. Nothing is recorded or uploaded.") {
        CheckBody(go)
    }
}

@Composable
private fun CheckBody(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val cal = remember { prefs.calibration }
    if (cal == null) {
        Text("Calibrate first, so the app knows your neutral and chin-up head position.")
        Button(onClick = { go(Screen.Calibrate) }) { Text("Calibrate") }
        return
    }
    val scope = rememberCoroutineScope()
    val recorder = remember { Recorder() }
    var phase by remember { mutableStateOf<Phase>(Phase.Ready) }
    var levels by remember { mutableStateOf(emptyList<Float>()) }
    var label by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { recorder.stop() } }

    StubBanner()
    when (val p = phase) {
        Phase.Ready, Phase.Listening -> {
            // The camera exists only during the check; leaving this branch releases it at once.
            val headPose = remember { HeadPose(ctx) }
            DisposableEffect(headPose) { onDispose { headPose.close() } }
            FrontCamera(headPose, Modifier.fillMaxWidth().aspectRatio(3f / 4f))

            if (p == Phase.Ready) {
                Text("Phone on a stand facing you, about 15 cm away, face in the circle. Have your inhaler ready.")
                Button(
                    onClick = {
                        phase = Phase.Listening
                        scope.launch {
                            val tTap = SystemClock.elapsedRealtime()
                            headPose.clear()
                            val pcm = try {
                                recorder.record(COUNTDOWN_MS + WINDOW_MS) { n, db ->
                                    val ms = n * 1000L / SAMPLE_RATE
                                    label = if (ms < COUNTDOWN_MS) "Keep still… ${3 - ms / 1000}"
                                    else "Now: breathe out, then breathe in slowly and press.  ${(COUNTDOWN_MS + WINDOW_MS - ms) / 1000} s"
                                    levels = (levels + Level.meter(db)).takeLast(WAVE_BARS)
                                }
                            } catch (e: Exception) {
                                phase = Phase.Failed("Microphone error: ${e.message}"); return@launch
                            }
                            val countdown = COUNTDOWN_MS * SAMPLE_RATE / 1000
                            if (pcm.size <= countdown) { phase = Phase.Ready; return@launch } // stopped early
                            val windowStart = recorder.firstSampleElapsedMs + COUNTDOWN_MS
                            val frames = headPose.between(windowStart, windowStart + WINDOW_MS)
                            phase = Phase.Analysing // camera released here

                            val window = pcm.copyOfRange(countdown, pcm.size)
                            val t0 = SystemClock.elapsedRealtime()
                            val det = withContext(Dispatchers.Default) { InhalerDetector.detect(window, SAMPLE_RATE) }
                            val detectorMs = SystemClock.elapsedRealtime() - t0

                            val faceFraction = Pitch.faceFraction(frames)
                            val press = det.t("actuation")
                            val pitch = if (press != null && faceFraction >= MIN_FACE_FRACTION) Pitch.nearest(frames, windowStart + press) else null
                            val score = Rules.score(det, pitch, cal)
                            val fps = frames.size * 1000f / WINDOW_MS
                            val rec = CheckRecord(
                                timestamp = System.currentTimeMillis(), detector = det, pitchAtPress = pitch,
                                faceSeenFraction = faceFraction, score = score,
                                checkMs = SystemClock.elapsedRealtime() - tTap, detectorMs = detectorMs,
                                cameraFps = fps, detectorStub = InhalerDetector.IS_STUB,
                            )
                            withContext(Dispatchers.IO) { CheckStore.save(ctx, rec) }
                            PerfLog.record(rec.checkMs, detectorMs, fps)
                            score.fix?.let { FixSpeaker.speak(it, prefs.lang) }
                            phase = Phase.Done(rec)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                ) { Text("Start") }
            } else {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Waveform(levels)
            }
        }
        Phase.Analysing -> Text("Checking…", style = MaterialTheme.typography.titleMedium)
        is Phase.Failed -> {
            Text(p.message, color = BadColor)
            Button(onClick = { phase = Phase.Ready }) { Text("Try again") }
        }
        is Phase.Done -> ResultView(p.rec, prefs.lang, onAgain = { levels = emptyList(); phase = Phase.Ready }, onHome = { go(Screen.Home) })
    }
}

@Composable
private fun ResultView(rec: CheckRecord, lang: String, onAgain: () -> Unit, onHome: () -> Unit) {
    val ctx = LocalContext.current
    val fix = rec.score.fix
    if (fix != null) {
        Text(Fix.text(ctx, fix, lang), style = MaterialTheme.typography.headlineSmall)
        OutlinedButton(onClick = { FixSpeaker.speak(fix, lang) }) { Text("Say it again") }
    } else {
        Text("Some steps could not be measured. Try again with your face in the circle.", style = MaterialTheme.typography.headlineSmall)
    }
    if (rec.detector.t("actuation") != null && rec.faceSeenFraction < MIN_FACE_FRACTION) {
        Text("I couldn't see your face; keep it in the circle.")
    }
    StepRows(rec.score)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onAgain) { Text("Try again") }
        OutlinedButton(onClick = onHome) { Text("Home") }
    }
    Text(
        "Detector ${rec.detectorMs} ms · camera %.0f fps · whole check %.1f s".format(rec.cameraFps, rec.checkMs / 1000f),
        style = MaterialTheme.typography.bodySmall,
    )
}
