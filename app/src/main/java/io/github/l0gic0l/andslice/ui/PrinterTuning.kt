package io.github.l0gic0l.andslice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.PrinterViewModel
import io.github.l0gic0l.andslice.PrinterViewModel.Tune
import io.github.l0gic0l.andslice.octoprint.PrinterMacro
import io.github.l0gic0l.andslice.octoprint.Temperature
import io.github.l0gic0l.andslice.octoprint.TemperatureSample
import io.github.l0gic0l.andslice.ui.expressive.RollingText
import io.github.l0gic0l.andslice.ui.expressive.TitledCard
import io.github.l0gic0l.andslice.ui.theme.corner
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** Speed, flow, fan and nozzle height of the running print. */
@Composable
internal fun TuningCard(printer: PrinterViewModel) {
    val t = printer.tuning ?: return
    val changed = (t.speedPercent ?: 100) != 100 || (t.flowPercent ?: 100) != 100
    TitledCard(
        Icons.Default.Tune, "Tune this print",
        trailing = {
            if (changed) {
                TextButton(onClick = {
                    if (t.speedPercent != null && t.speedPercent != 100) printer.setTuning(Tune.Speed, 100)
                    if (t.flowPercent != null && t.flowPercent != 100) printer.setTuning(Tune.Flow, 100)
                }) { Text("Reset") }
            }
        },
    ) {
        t.speedPercent?.let { PercentRow("Speed", it, 5, 50..200) { v -> printer.setTuning(Tune.Speed, v) } }
        t.flowPercent?.let { PercentRow("Flow", it, 1, 75..125) { v -> printer.setTuning(Tune.Flow, v) } }
        t.fanPercent?.let { PercentRow("Fan", it, 10, 0..100) { v -> printer.setTuning(Tune.Fan, v) } }
        t.zOffset?.let { z ->
            val shown = if (abs(z) < 0.0005) 0.0 else z
            StepRow(
                "Nozzle height", String.format(Locale.US, "%+.2f mm", shown), "Lower the nozzle", "Raise the nozzle",
                { printer.adjustHeight(-HEIGHT_STEP) }, { printer.adjustHeight(HEIGHT_STEP) },
            )
        }
        Text(
            if (printer.tuningReported) {
                "Changes last until the printer restarts, or something sets them again."
            } else {
                "OctoPrint does not report these, so they show only what was changed here."
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val HEIGHT_STEP = 0.02

@Composable
private fun PercentRow(label: String, value: Int, step: Int, range: IntRange, onChange: (Int) -> Unit) = StepRow(
    label, "$value %", "Less ${label.lowercase()}", "More ${label.lowercase()}",
    // On to the next full step, from a value that was set elsewhere.
    { onChange((ceil(value / step.toDouble()).toInt() * step - step).coerceIn(range)) },
    { onChange((value / step * step + step).coerceIn(range)) },
    canLower = value > range.first, canRaise = value < range.last,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepRow(
    label: String,
    value: String,
    lower: String,
    raise: String,
    onLower: () -> Unit,
    onRaise: () -> Unit,
    canLower: Boolean = true,
    canRaise: Boolean = true,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        FilledTonalIconButton(onLower, enabled = canLower, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Remove, lower) }
        Box(Modifier.widthIn(min = 120.dp), contentAlignment = Alignment.Center) {
            RollingText(value, style = MaterialTheme.typography.titleLarge)
        }
        FilledTonalIconButton(onRaise, enabled = canRaise, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Add, raise) }
    }
}

/** Both heaters over the last ten minutes; dashed is what they are set to. */
@Composable
internal fun TemperatureCard(samples: List<TemperatureSample>) {
    val scheme = MaterialTheme.colorScheme
    val lines = listOf<Triple<String, Color, (TemperatureSample) -> Temperature?>>(
        Triple("Hotend", scheme.primary) { it.hotend },
        Triple("Bed", scheme.tertiary) { it.bed },
    ).filter { (_, _, of) -> samples.any { of(it) != null } }
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    TitledCard(Icons.Default.Thermostat, "Last 10 minutes") {
        Canvas(
            Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = "Temperatures over the last 10 minutes" },
        ) {
            val highest = samples.maxOf { s -> lines.maxOf { (_, _, of) -> of(s)?.let { maxOf(it.actual, it.target) } ?: 0.0 } }
            val top = (ceil((highest + 5) / 50).toInt() * 50).coerceAtLeast(50)
            val left = 36.dp.toPx()
            val bottom = size.height - 8.dp.toPx()
            val head = 8.dp.toPx()
            val end = samples.last().timeMs
            fun x(time: Long) = left + (size.width - left) * (1 - (end - time) / PrinterViewModel.TEMPERATURE_SPAN_MS.toFloat())
            fun y(celsius: Double) = bottom - (bottom - head) * (celsius / top).toFloat().coerceIn(0f, 1f)

            for (mark in 0..top step if (top > 150) 100 else 50) {
                val at = y(mark.toDouble())
                drawLine(scheme.outlineVariant, Offset(left, at), Offset(size.width, at), 1.dp.toPx())
                val text = measurer.measure("$mark°", labels)
                drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), at - text.size.height / 2f))
            }
            for ((_, color, of) in lines) {
                fun path(value: (Temperature) -> Double?) = Path().apply {
                    var last: Long? = null
                    for (s in samples) {
                        val v = of(s)?.let(value)
                        if (v == null || x(s.timeMs) < left) {
                            last = null
                            continue
                        }
                        // No line over a time when nothing was recorded.
                        if (last == null || s.timeMs - last > 30_000) moveTo(x(s.timeMs), y(v)) else lineTo(x(s.timeMs), y(v))
                        last = s.timeMs
                    }
                }
                drawPath(path { t -> t.target.takeIf { it > 0 } }, color.copy(alpha = 0.6f), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
                drawPath(path { it.actual }, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            lines.forEach { (name, color, _) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, corner(5.dp)))
                    Spacer(Modifier.width(6.dp))
                    Text(name, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** The commands stored on the printer. During a print each asks first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MacrosCard(printer: PrinterViewModel) {
    var confirm by remember { mutableStateOf<PrinterMacro?>(null) }
    val busy = printer.status?.let { it.printing || it.paused } ?: true
    TitledCard(Icons.Default.Bolt, "Macros") {
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                printer.macros.forEach { macro ->
                    AssistChip(
                        onClick = { if (busy) confirm = macro else printer.runMacro(macro) },
                        label = { Text(macro.label) }, enabled = printer.status != null,
                    )
                }
            }
        }
    }
    confirm?.let { macro ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Default.Bolt, null) },
            title = { Text("Run ${macro.label}?") },
            text = { Text("A print is running. The macro runs in the middle of it and can spoil it.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    printer.runMacro(macro)
                }) { Text("Run") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
