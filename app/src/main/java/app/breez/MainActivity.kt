package app.breez

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.breez.perf.PerfLog
import app.breez.speech.FixSpeaker
import app.breez.ui.CalibrateScreen
import app.breez.ui.CheckScreen
import app.breez.ui.HistoryScreen
import app.breez.ui.ShakeScreen
import app.breez.ui.HomeScreen
import app.breez.ui.PerfScreen
import app.breez.ui.RecorderScreen
import app.breez.ui.ReplayScreen

enum class Screen { Home, Recorder, Replay, Calibrate, Check, History, Perf, Shake }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FixSpeaker.init(applicationContext)
        PerfLog.init(applicationContext)
        setContent { BreezApp() }
    }

    override fun onDestroy() {
        if (isFinishing) FixSpeaker.shutdown()
        super.onDestroy()
    }
}

private val Colors = lightColorScheme(
    primary = Color(0xFF1F6F8B),
    secondary = Color(0xFF3A8F6B),
    error = Color(0xFFC0392B),
)

@Composable
fun BreezApp() {
    MaterialTheme(colorScheme = Colors) {
        var screen by rememberSaveable { mutableStateOf(Screen.Home) }
        val go: (Screen) -> Unit = { screen = it }
        BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            when (screen) {
                Screen.Shake -> ShakeScreen(go)
                Screen.Home -> HomeScreen(go)
                Screen.Recorder -> RecorderScreen(go)
                Screen.Replay -> ReplayScreen(go)
                Screen.Calibrate -> CalibrateScreen(go)
                Screen.Check -> CheckScreen(go)
                Screen.History -> HistoryScreen(go)
                Screen.Perf -> PerfScreen(go)
            }
        }
    }
}
