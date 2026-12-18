package app.breez.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.breez.Prefs
import app.breez.Screen

@Composable
fun HomeScreen(go: (Screen) -> Unit) {
    val prefs = Prefs(LocalContext.current)
    var team by remember { mutableStateOf(prefs.teamMode) }
    var lang by remember { mutableStateOf(prefs.lang) }
    val calibrated = prefs.calibration != null
    val wide = Modifier.fillMaxWidth().height(56.dp)

    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Breez",
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.primary,
            // Long-press shows or hides the team tools (hide them before a demo).
            modifier = Modifier.pointerInput(Unit) {
                detectTapGestures(onLongPress = { team = !team; prefs.teamMode = team })
            },
        )
        Text("Practise your inhaler technique. The phone listens and watches, then tells you one thing to fix.")
        StubBanner()
        Spacer(Modifier.height(8.dp))

        Button(onClick = { go(if (calibrated) Screen.Check else Screen.Calibrate) }, modifier = wide) {
            Text("Check my puff")
        }
        OutlinedButton(onClick = { go(Screen.Shake) }, modifier = wide) { Text("Hand shake test") }
        OutlinedButton(onClick = { go(Screen.History) }, modifier = wide) { Text("History") }
        OutlinedButton(onClick = { go(Screen.Calibrate) }, modifier = wide) {
            Text(if (calibrated) "Calibrate again" else "Calibrate (20 s, first time)")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voice:", modifier = Modifier.padding(top = 14.dp))
            FilterChip(selected = lang == "en", onClick = { lang = "en"; prefs.lang = "en" }, label = { Text("English") })
            FilterChip(selected = lang == "hi", onClick = { lang = "hi"; prefs.lang = "hi" }, label = { Text("हिन्दी") })
        }

        if (team) {
            Spacer(Modifier.height(8.dp))
            Heading("Team tools")
            OutlinedButton(onClick = { go(Screen.Recorder) }, modifier = wide) { Text("Recorder (data collection)") }
            OutlinedButton(onClick = { go(Screen.Replay) }, modifier = wide) { Text("Replay a WAV through the detector") }
            OutlinedButton(onClick = { go(Screen.Perf) }, modifier = wide) { Text("Perf") }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "A practice tool. It does not diagnose or treat anything. Everything runs on this phone; the app has no internet permission.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
