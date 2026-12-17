package app.breez.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.breez.score.Score
import app.breez.score.StepResult
import app.breez.score.StepStatus
import kotlin.math.abs
import kotlin.math.roundToInt

private val TITLES = mapOf(
    1 to "Pressed as you started breathing in",
    2 to "Breathed in for 3 s or more",
    3 to "Held your breath for 5 s or more",
    4 to "Chin up during the puff",
)

/** The four step rows, green / red / grey, each with the measured number. */
@Composable
fun StepRows(score: Score) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        score.steps.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val color = when (s.status) { StepStatus.OK -> OkColor; StepStatus.BAD -> BadColor; StepStatus.UNKNOWN -> UnknownColor }
                Box(Modifier.size(16.dp).background(color, CircleShape))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(TITLES[s.step] ?: "Step ${s.step}", style = MaterialTheme.typography.bodyLarge)
                    Text(measured(s), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("Thresholds are Breez design choices for practice, not clinical limits.", style = MaterialTheme.typography.bodySmall)
    }
}

fun measured(s: StepResult): String {
    val v = s.value ?: return if (s.step == 4) "Not measured (face not seen or not calibrated)" else "Not measured"
    val sec = abs(v) / 1000f
    return when (s.step) {
        1 -> if (v < 0) "Pressed %.1f s before breathing in".format(sec) else "Pressed %.1f s after you started breathing in".format(sec)
        2 -> "Breath in lasted %.1f s".format(sec)
        3 -> "Held %.1f s".format(sec)
        else -> "Chin at ${(v * 100).roundToInt()}% of your chin-up position"
    }
}
