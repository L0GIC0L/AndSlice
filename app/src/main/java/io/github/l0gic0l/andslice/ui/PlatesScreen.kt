package io.github.l0gic0l.andslice.ui

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.SavedPlate
import io.github.l0gic0l.andslice.SlicerViewModel
import io.github.l0gic0l.andslice.ui.expressive.EmptyNotice
import io.github.l0gic0l.andslice.ui.motion.pressScale
import io.github.l0gic0l.andslice.ui.theme.corner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The plates kept in the app, as pictures. A touch opens one in place of what is on the plate. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlatesScreen(vm: SlicerViewModel, snackbar: SnackbarHostState, onBack: () -> Unit, onOpen: (SavedPlate, slice: Boolean) -> Unit) {
    var renaming by remember { mutableStateOf<SavedPlate?>(null) }
    var deleting by remember { mutableStateOf<SavedPlate?>(null) }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Saved plates", fontWeight = FontWeight.Bold) },
            )
        },
    ) { padding ->
        if (vm.plates.all.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyNotice(
                    Icons.Default.Bookmarks, "No saved plates",
                    "Choose Keep this plate in the menu of the plate, and it waits here with its settings to be printed again.",
                )
            }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(160.dp), Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(vm.plates.all, key = { it.folder.name }) { plate ->
                    PlateCard(
                        plate, Modifier.animateItem(),
                        onOpen = { onOpen(plate, false) }, onSlice = { onOpen(plate, true) },
                        onRename = { renaming = plate }, onDelete = { deleting = plate },
                    )
                }
            }
        }
    }
    renaming?.let { plate ->
        PlateNameDialog(
            "Rename the plate", plate.name, "Rename", problem = { name -> "Another plate has this name.".takeIf { vm.plates.named(name).let { it != null && it != plate } } },
            onDismiss = { renaming = null },
        ) { vm.renamePlate(plate, it) }
    }
    deleting?.let { plate ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${plate.name}?") },
            text = { Text("The saved plate is gone for good. What is on the plate now stays.") },
            confirmButton = { TextButton(onClick = { deleting = null; vm.deletePlate(plate) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlateCard(plate: SavedPlate, modifier: Modifier, onOpen: () -> Unit, onSlice: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier.pressScale(interaction, 0.97f).clip(corner(24.dp)).clickable(interaction, LocalIndication.current, onClickLabel = "Open", onClick = onOpen),
        shape = corner(24.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            PlatePicture(plate.picture, Modifier.fillMaxWidth().aspectRatio(1f))
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(plate.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val day = remember(plate.savedAt) { DateUtils.getRelativeTimeSpanString(plate.savedAt, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS) }
                    Text(
                        (if (plate.objects == 1) "1 object" else "${plate.objects} objects") + " · $day", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        plate.printer, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PlateMenu(plate.name, onSlice, onRename, onDelete)
            }
        }
    }
}

@Composable
private fun PlateMenu(name: String, onSlice: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Options of $name") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Open and slice") }, leadingIcon = { Icon(Icons.Default.Layers, null) }, onClick = { open = false; onSlice() })
            DropdownMenuItem(text = { Text("Rename…") }, leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text("Delete…") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun PlatePicture(file: File, modifier: Modifier) {
    val picture by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        when (val shown = picture) {
            null -> Icon(Icons.Default.ViewInAr, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
            else -> Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** Asks for the name to keep the plate under; one that is taken is replaced. */
@Composable
fun KeepPlateDialog(vm: SlicerViewModel, onDismiss: () -> Unit) =
    PlateNameDialog(
        "Keep this plate", vm.plateName, "Keep", note = { name -> "Replaces the plate saved under this name.".takeIf { vm.plates.named(name) != null } },
        onDismiss = onDismiss, onDone = vm::keepPlate,
    )

/** [note] tells something about a name, [problem] why it cannot be used. */
@Composable
private fun PlateNameDialog(
    title: String, start: String, action: String, note: (String) -> String? = { null }, problem: (String) -> String? = { null },
    onDismiss: () -> Unit, onDone: (String) -> Unit,
) {
    var name by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val wrong = problem(name)
            val below = wrong ?: note(name)
            OutlinedTextField(
                name, { name = it }, label = { Text("Name") }, singleLine = true, isError = wrong != null, modifier = Modifier.fillMaxWidth(),
                supportingText = below?.let { { Text(it) } },
            )
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onDone(name) }, enabled = name.isNotBlank() && problem(name) == null) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
