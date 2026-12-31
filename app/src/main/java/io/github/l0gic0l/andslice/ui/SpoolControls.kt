package io.github.l0gic0l.andslice.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.SlicerViewModel
import io.github.l0gic0l.andslice.printers.Spool
import java.util.Locale

private fun grams(value: Double) = String.format(Locale.US, "%.0f g", value)

/** Which spool is in a slot, and what is left on it. */
@Composable
internal fun SpoolPicker(vm: SlicerViewModel, slot: Int) {
    val spools = vm.spools
    val current = spools.inSlot(vm.printer, slot)
    var editing by remember { mutableStateOf<Spool?>(null) }
    Column {
        Text("Spool", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            spools.all.forEach { s ->
                FilterChip(
                    selected = s.id == current?.id,
                    // A tap on the one that is in the slot takes it out.
                    onClick = { vm.useSpool(slot, s.takeIf { it.id != current?.id }) },
                    label = { Text("${s.name} · ${grams(s.left)}") }, leadingIcon = { SlotDot(s.color, size = 18.dp) },
                )
            }
            AssistChip(
                onClick = { editing = vm.newSpool(slot) }, label = { Text("Add spool") },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) },
            )
        }
        if (current != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LinearProgressIndicator(progress = { current.share }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${grams(current.left)} of ${grams(current.full)} left", Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { editing = current }) { Icon(Icons.Default.Edit, "Edit spool") }
            }
        } else if (spools.all.isEmpty()) {
            Text(
                "Add the spool that is loaded to see what is left on it, and whether it lasts for a print.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    editing?.let { spool ->
        val known = spools.all.any { it.id == spool.id }
        SpoolDialog(
            spool, known, onDismiss = { editing = null },
            onRemove = {
                editing = null
                spools.remove(spool.id)
            },
        ) {
            editing = null
            spools.save(it)
            if (!known) spools.place(vm.printer, slot, it.id)
        }
    }
}

/** What is entered about a spool. */
internal class SpoolDraft(private val spool: Spool, val known: Boolean) {
    var name by mutableStateOf(spool.name)
    var full by mutableStateOf(String.format(Locale.US, "%.0f", spool.full)); private set
    var left by mutableStateOf(String.format(Locale.US, "%.0f", spool.left)); private set
    // A new spool is full until something else is entered.
    private var leftTouched = known

    fun enterFull(text: String) {
        full = digits(text)
        if (!leftTouched) left = full
    }

    fun enterLeft(text: String) {
        left = digits(text)
        leftTouched = true
    }

    private fun digits(text: String) = text.filter(Char::isDigit).take(5)

    /** The spool as entered, or null while something is missing. */
    val result: Spool?
        get() {
            val f = full.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
            val l = left.toDoubleOrNull() ?: return null
            return if (name.isBlank()) null else spool.copy(name = name.trim(), full = maxOf(f, l), left = l)
        }
}

@Composable
private fun SpoolDialog(spool: Spool, known: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit, onSave: (Spool) -> Unit) {
    val draft = remember { SpoolDraft(spool, known) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { SlotDot(spool.color, size = 28.dp) },
        title = { Text(if (known) "Spool" else "New spool") },
        text = { SpoolFields(draft, onRemove) },
        confirmButton = { TextButton(enabled = draft.result != null, onClick = { draft.result?.let(onSave) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun SpoolFields(draft: SpoolDraft, onRemove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(draft.name, { draft.name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("When full", "g", draft.full, draft::enterFull, Modifier.weight(1f))
            NumberField("Left now", "g", draft.left, draft::enterLeft, Modifier.weight(1f))
        }
        Text(
            "The weight of the filament alone. To check, weigh the spool and take off the empty one's weight, often 130 to 250 g.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (draft.known) TextButton(onClick = onRemove) { Text("Remove spool", color = MaterialTheme.colorScheme.error) }
    }
}

/** What the sliced plate leaves on its spools, with a warning for one that will not last. */
@Composable
internal fun SpoolForecast(vm: SlicerViewModel) {
    val result = vm.result ?: return
    val uses = vm.spools.uses(vm.printer, result)
    if (uses.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            uses.forEach { use ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val ok = use.enough || vm.spoolsCounted
                    if (ok) SlotDot(use.spool.color, size = 16.dp) else Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            vm.spoolsCounted -> "${use.spool.name}: ${grams(use.spool.left)} left"
                            use.enough -> "${use.spool.name}: ${grams(use.after)} left after this"
                            else -> "${use.spool.name}: only ${grams(use.spool.left)} left, ${grams(use.grams)} needed"
                        },
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        // A print started from the app counts by itself; this is for one started at the printer.
        TextButton(onClick = vm::countPrint, enabled = !vm.spoolsCounted) { Text(if (vm.spoolsCounted) "Counted" else "Mark printed") }
    }
}
