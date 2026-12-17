package app.breez.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import app.breez.audio.Level
import app.breez.audio.Recorder
import app.breez.score.Calibration
import app.breez.score.Rules
import app.breez.vision.HeadPose
import app.breez.vision.Pitch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** First-run calibration (20 s): noise floor, neutral pitch, chin-up pitch. */
@Composable
fun CalibrateScreen(go: (Screen) -> Unit) = Page("Calibrate", go) {
    PermissionGate(MIC_AND_CAMERA, "Calibration needs the microphone and the front camera. Nothing is recorded or uploaded.") {
        CalibrateBody(go)
    }
}

@Composable
private fun CalibrateBody(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val headPose = remember { HeadPose(ctx) }
    DisposableEffect(headPose) { onDispose { headPose.close() } }

    var running by remember { mutableStateOf(false) }
    var instruction by remember { mutableStateOf("Put the phone on a stand about 15 cm from your face, with your face inside the circle. Then tap Start.") }
    var done by remember { mutableStateOf<Calibration?>(null) }

    /** Gives the user [readyMs] to get into position, then averages pitch over [measureMs]. */
    suspend fun measurePitch(readyMs: Long = 1500, measureMs: Long = 2000): Float? {
        delay(readyMs)
        val t0 = SystemClock.elapsedRealtime()
        delay(measureMs)
        return Pitch.mean(headPose.between(t0, t0 + measureMs))
    }

    if (done == null) FrontCamera(headPose, Modifier.fillMaxWidth().aspectRatio(3f / 4f))
    Text(instruction, style = MaterialTheme.typography.titleMedium)

    done?.let {
        Text("Saved. Neutral %.1f°, chin-up %.1f°, room noise %.0f dB.".format(it.neutralPitch, it.chinUpPitch, it.noiseFloorDb))
        Button(onClick = { go(Screen.Check) }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Check my puff") }
    }

    if (!running && done == null) {
        Button(
            onClick = {
                running = true
                scope.launch {
                    try {
                        instruction = "1/3  Stay quiet for 3 seconds…"
                        val noise = Level.dbfs(Recorder().record(3000))

                        instruction = "2/3  Look straight at the phone and keep still…"
                        val neutral = measurePitch()
                        if (neutral == null) { instruction = "I couldn't see your face. Keep it inside the circle and tap Start again."; return@launch }

                        instruction = "3/3  Now lift your chin slightly, as if using your inhaler, and hold…"
                        val chinUp = measurePitch()
                        if (chinUp == null) { instruction = "I couldn't see your face. Keep it inside the circle and tap Start again."; return@launch }

                        if (abs(chinUp - neutral) < Rules.MIN_CALIBRATION_SPAN_DEG) {
                            instruction = "Your chin did not move enough. Tap Start and lift your chin a little more in step 3."
                            return@launch
                        }
                        val cal = Calibration(neutral, chinUp, noise)
                        Prefs(ctx).calibration = cal
                        instruction = "Done."
                        done = cal
                    } catch (e: Exception) {
                        instruction = "Error: ${e.message}"
                    } finally {
                        running = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Start") }
    }
}
