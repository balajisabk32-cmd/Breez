package app.breez.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.breez.Prefs
import app.breez.Screen
import app.breez.check.CheckStore
import app.breez.score.Fix
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(go: (Screen) -> Unit) = Page("History", go) {
    val ctx = LocalContext.current
    val checks = remember { CheckStore.list(ctx) }
    val lang = remember { Prefs(ctx).lang }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    if (checks.isEmpty()) Text("No checks yet.")
    checks.forEach { c ->
        Column {
            Text("${c.score.stepsOk} of 4 steps OK" + if (c.detectorStub) "  (test detector)" else "", style = MaterialTheme.typography.titleMedium)
            Text(fmt.format(Date(c.timestamp)), style = MaterialTheme.typography.bodySmall)
            c.score.fix?.let { Text(Fix.text(ctx, it, lang), style = MaterialTheme.typography.bodyMedium) }
        }
        HorizontalDivider()
    }
}
