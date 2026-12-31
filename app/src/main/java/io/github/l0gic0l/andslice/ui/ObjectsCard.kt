package io.github.l0gic0l.andslice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.PrinterViewModel
import io.github.l0gic0l.andslice.octoprint.PlateObject
import io.github.l0gic0l.andslice.ui.expressive.StackRow
import io.github.l0gic0l.andslice.ui.expressive.TitledCard
import io.github.l0gic0l.andslice.ui.theme.corner

/** The objects of the running print from above, and as a list. A tap offers to skip one. */
@Composable
internal fun ObjectsCard(printer: PrinterViewModel) {
    val objects = printer.plateObjects
    // By name, since the list is read anew every two seconds.
    var asking by remember { mutableStateOf<String?>(null) }
    val left = objects.count { !it.skipped }
    TitledCard(Icons.Default.Category, "Objects") {
        if (objects.any { it.outline.isNotEmpty() }) PlateMap(objects) { if (!it.skipped) asking = it.name }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            objects.forEachIndexed { i, o ->
                StackRow(
                    i, objects.size,
                    title = { Text(o.label, textDecoration = if (o.skipped) TextDecoration.LineThrough else null) },
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    leading = { Number(i + 1, o) },
                    trailing = {
                        when {
                            o.skipped -> Text("Skipped")
                            o.current -> Text("Printing")
                        }
                    },
                    onClick = if (o.skipped) null else ({ asking = o.name }),
                )
            }
        }
        Text(
            "Tap an object that came loose. The printer leaves it out and finishes the others.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    objects.firstOrNull { it.name == asking && !it.skipped }?.let { o ->
        AlertDialog(
            onDismissRequest = { asking = null },
            icon = { Icon(Icons.Default.Category, null) },
            title = { Text(if (left > 1) "Skip ${o.label}?" else "This is the last object") },
            text = {
                Text(
                    if (left > 1) {
                        "The printer stops working on object ${objects.indexOf(o) + 1} and finishes the others. This cannot be undone."
                    } else {
                        "To stop it, cancel the print instead."
                    }
                )
            },
            confirmButton = {
                if (left > 1) {
                    TextButton(onClick = {
                        asking = null
                        printer.skipObject(o)
                    }) { Text("Skip") }
                } else {
                    TextButton(onClick = { asking = null }) { Text("OK") }
                }
            },
            dismissButton = if (left > 1) ({ TextButton(onClick = { asking = null }) { Text("Keep") } }) else null,
        )
    }
}

@Composable
private fun Number(number: Int, o: PlateObject) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when {
        o.skipped -> scheme.surfaceContainer to scheme.onSurfaceVariant
        o.current -> scheme.primary to scheme.onPrimary
        else -> scheme.primaryContainer to scheme.onPrimaryContainer
    }
    Surface(shape = corner(16.dp), color = container, contentColor = content) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.labelLarge) }
    }
}

/** The outlines from above, front at the bottom, numbered as in the list. The list below says the same to TalkBack. */
@Composable
private fun PlateMap(objects: List<PlateObject>, onTap: (PlateObject) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val points = objects.flatMap { it.outline }
    val view = PlateView(
        points.minOf { it.first } - MARGIN, points.minOf { it.second } - MARGIN, points.maxOf { it.first } + MARGIN, points.maxOf { it.second } + MARGIN,
    )
    Surface(shape = corner(20.dp), color = scheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio((view.width / view.height).coerceIn(1f, 3f)).heightIn(min = 96.dp).pointerInput(objects) {
                detectTapGestures { at ->
                    val (x, y) = view.toPlate(at, Size(size.width.toFloat(), size.height.toFloat()))
                    // The smallest around the finger, for one that stands inside another.
                    objects.filter { contains(it.outline, x, y) }.minByOrNull { area(it.outline) }?.let(onTap)
                }
            },
        ) {
            objects.forEachIndexed { i, o ->
                if (o.outline.isEmpty()) return@forEachIndexed
                val corners = o.outline.map { (x, y) -> view.toScreen(x, y, size) }
                val path = Path().apply {
                    corners.forEachIndexed { n, p -> if (n == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                    close()
                }
                val (fill, ink) = when {
                    o.skipped -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
                    o.current -> scheme.primary to scheme.onPrimary
                    else -> scheme.primaryContainer to scheme.onPrimaryContainer
                }
                drawPath(path, fill)
                drawPath(path, if (o.skipped) scheme.outlineVariant else scheme.primary, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
                val text = measurer.measure("${i + 1}", style.copy(color = ink))
                val middle = Offset((corners.minOf { it.x } + corners.maxOf { it.x }) / 2, (corners.minOf { it.y } + corners.maxOf { it.y }) / 2)
                drawText(text, topLeft = middle - Offset(text.size.width / 2f, text.size.height / 2f))
            }
        }
    }
}

private const val MARGIN = 8f

/** Fits a part of the plate into a drawing, in proportion and centered. */
internal class PlateView(private val minX: Float, private val minY: Float, private val maxX: Float, private val maxY: Float) {
    val width get() = maxX - minX
    val height get() = maxY - minY

    private fun scale(size: Size) = minOf(size.width / width, size.height / height)

    fun toScreen(x: Float, y: Float, size: Size) = scale(size).let { s ->
        Offset(size.width / 2 + (x - (minX + maxX) / 2) * s, size.height / 2 - (y - (minY + maxY) / 2) * s)
    }

    fun toPlate(at: Offset, size: Size) = scale(size).let { s ->
        (at.x - size.width / 2) / s + (minX + maxX) / 2 to (size.height / 2 - at.y) / s + (minY + maxY) / 2
    }
}

/** Whether a point is inside an outline: a ray to the right crosses it an odd number of times. */
internal fun contains(outline: List<Pair<Float, Float>>, x: Float, y: Float): Boolean {
    var inside = false
    for (i in outline.indices) {
        val (ax, ay) = outline[i]
        val (bx, by) = outline[(i + 1) % outline.size]
        if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
    }
    return inside
}

private fun area(outline: List<Pair<Float, Float>>): Float =
    kotlin.math.abs(outline.indices.sumOf { i ->
        val (ax, ay) = outline[i]
        val (bx, by) = outline[(i + 1) % outline.size]
        (ax * by - bx * ay).toDouble()
    }.toFloat() / 2)
