package io.github.l0gic0l.andslice.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.PrinterViewModel
import io.github.l0gic0l.andslice.octoprint.PrintRecord
import io.github.l0gic0l.andslice.octoprint.PrinterFile
import io.github.l0gic0l.andslice.ui.expressive.ConnectedChoice
import io.github.l0gic0l.andslice.ui.expressive.StackRow
import io.github.l0gic0l.andslice.ui.expressive.TabPages
import io.github.l0gic0l.andslice.ui.expressive.TitledCard
import io.github.l0gic0l.andslice.ui.theme.corner
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private const val COLLAPSED_ROWS = 6

/** The G-code on the printer, to print again or delete, and the printer's recent prints. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PrinterFilesCard(printer: PrinterViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    /** Path and name. */
    var confirmPrint by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmDelete by remember { mutableStateOf<PrinterFile?>(null) }
    LaunchedEffect(printer.activeId) { printer.loadFiles() }
    // Nothing starts while a print runs, or before the printer has answered.
    val canPrint = printer.status?.let { !it.printing && !it.paused } ?: false
    val files = printer.files

    TitledCard(
        Icons.Default.FolderOpen, "Files",
        trailing = {
            // As high as the heading's text, so that the card starts like the others; the touch reaches further.
            Box(Modifier.size(24.dp).requiredSize(48.dp), contentAlignment = Alignment.Center) {
                if (printer.loadingFiles) {
                    LoadingIndicator(Modifier.size(28.dp))
                } else {
                    IconButton(onClick = printer::loadFiles) { Icon(Icons.Default.Refresh, "Refresh files", Modifier.size(20.dp)) }
                }
            }
        },
    ) {
        if (printer.history.isNotEmpty()) {
            ConnectedChoice(listOf("On the printer", "History"), tab) {
                tab = it
                expanded = false
            }
        }
        val note: String? = when {
            printer.filesError != null -> printer.filesError
            files == null -> "Loading…"
            tab == 0 && files.isEmpty() -> "No G-code on the printer yet. Prints sent from the app show up here."
            else -> null
        }
        if (note != null) {
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TabPages(if (printer.history.isEmpty()) 0 else tab) { page ->
                val total = if (page == 0) files.orEmpty().size else printer.history.size
                val shown = if (expanded) total else minOf(total, COLLAPSED_ROWS)
                Column(
                    Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (page == 0) {
                        files.orEmpty().take(shown).forEachIndexed { i, file ->
                            FileRow(printer, file, i, shown, canPrint, onPrint = { confirmPrint = file.path to file.name }, onDelete = { confirmDelete = file })
                        }
                    } else {
                        printer.history.take(shown).forEachIndexed { i, record ->
                            HistoryRow(record, i, shown, canPrint && record.exists, onPrint = { confirmPrint = record.path to record.name })
                        }
                    }
                    ShowAll(total, expanded) { expanded = !expanded }
                }
            }
        }
    }

    confirmPrint?.let { (path, name) ->
        AlertDialog(
            onDismissRequest = { confirmPrint = null },
            icon = { Icon(Icons.Default.Print, null) },
            title = { Text("Print $name?") },
            text = { Text("Make sure the bed is clear before starting a print remotely.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPrint = null
                    printer.printFile(path, name)
                }) { Text("Print") }
            },
            dismissButton = { TextButton(onClick = { confirmPrint = null }) { Text("Cancel") } },
        )
    }
    confirmDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Default.Delete, null) },
            title = { Text("Delete ${file.name}?") },
            text = { Text("The file is removed from the printer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    printer.deleteFile(file)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun ShowAll(count: Int, expanded: Boolean, onToggle: () -> Unit) {
    if (count <= COLLAPSED_ROWS) return
    TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Text(if (expanded) "Show fewer" else "Show all $count")
    }
}

@Composable
private fun FileRow(printer: PrinterViewModel, file: PrinterFile, index: Int, count: Int, canPrint: Boolean, onPrint: () -> Unit, onDelete: () -> Unit) {
    LaunchedEffect(file.path, file.detailed) { printer.loadDetails(file) }
    StackRow(
        index, count, color = MaterialTheme.colorScheme.surfaceContainerHighest,
        title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        subtitle = {
            Text(
                listOfNotNull(
                    file.estimatedSeconds?.let { formatDuration(it.toDouble()) },
                    String.format(Locale.US, "%.1f MB", file.size / 1e6),
                    file.modified.takeIf { it > 0 }?.let(::formatDate),
                ).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leading = {
            Surface(
                shape = corner(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    RemoteImage(file.thumbnailUrl, printer.apiKey, Modifier.size(48.dp).clip(corner(12.dp))) {
                        Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        trailing = {
            Row {
                IconButton(onClick = onPrint, enabled = canPrint) { Icon(Icons.Default.Print, "Print ${file.name}") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete ${file.name}") }
            }
        },
    )
}

@Composable
private fun HistoryRow(record: PrintRecord, index: Int, count: Int, canPrint: Boolean, onPrint: () -> Unit) {
    val (icon, label, tint) = when (record.status) {
        "completed" -> Triple(Icons.Default.CheckCircle, "Finished", MaterialTheme.colorScheme.primary)
        "cancelled" -> Triple(Icons.Default.Cancel, "Canceled", MaterialTheme.colorScheme.onSurfaceVariant)
        "in_progress" -> Triple(Icons.Default.Schedule, "Printing", MaterialTheme.colorScheme.tertiary)
        else -> Triple(Icons.Default.ErrorOutline, "Failed", MaterialTheme.colorScheme.error)
    }
    StackRow(
        index, count, color = MaterialTheme.colorScheme.surfaceContainerHighest,
        title = { Text(record.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        subtitle = {
            Text(
                listOfNotNull(
                    label,
                    record.started.takeIf { it > 0 }?.let(::formatDate),
                    record.printSeconds.takeIf { it > 0 }?.let { formatDuration(it.toDouble()) },
                ).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leading = { Icon(icon, label, tint = tint) },
        trailing = {
            IconButton(onClick = onPrint, enabled = canPrint) { Icon(Icons.Default.Replay, "Print ${record.name} again") }
        },
    )
}

private fun formatDate(epochSeconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochSeconds * 1000))
