package app.breez.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.breez.Screen
import app.breez.perf.PerfLog

/** Median and max of each numeric PerfLog column over the last 20 checks. */
@Composable
fun PerfScreen(go: (Screen) -> Unit) = Page("Perf", go) {
    val rows = remember { PerfLog.lastRows(20) }
    if (rows.isEmpty()) {
        Text("No checks logged yet. (PerfLog is a stub until Santhosh's module lands.)")
        return@Page
    }
    Text("Last ${rows.size} checks")
    rows.first().keys.filter { it != "timestamp" }.forEach { col ->
        val v = rows.mapNotNull { it[col]?.toDoubleOrNull() }.filter { !it.isNaN() }.sorted()
        if (v.isEmpty()) Text("$col: no numbers")
        else Text("%-18s median %.1f   max %.1f".format(col, median(v), v.last()))
    }
}

private fun median(sorted: List<Double>): Double =
    if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
