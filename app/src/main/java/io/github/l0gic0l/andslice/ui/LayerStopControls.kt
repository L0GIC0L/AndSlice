package io.github.l0gic0l.andslice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.github.l0gic0l.andslice.SlicerViewModel
import io.github.l0gic0l.andslice.engine.LayerStop
import io.github.l0gic0l.andslice.engine.LayerStops
import io.github.l0gic0l.andslice.engine.StopType
import io.github.l0gic0l.andslice.ui.theme.corner

private fun LayerStop.title() = when (type) {
    StopType.PAUSE -> "Pause"
    StopType.FILAMENT -> "Change filament"
    StopType.SLOT -> "Slot $slot"
}

/** Below the top layer's label: pauses or changes the filament before that layer. */
@Composable
fun LayerStopButton(vm: SlicerViewModel, layer: Int, zs: List<Double>) {
    val z = zs.getOrNull(layer) ?: return
    // Nothing is printed yet before the first layer.
    if (!vm.canStopAtLayers || layer < 1) return
    var open by remember { mutableStateOf(false) }
    val here = vm.layerStops.stops.firstOrNull { LayerStops.layer(it.z, zs) == layer }
    fun choose(type: StopType, slot: Int = 1) {
        open = false
        vm.addLayerStop(here?.z ?: z, type, slot)
    }
    Box {
        if (here == null) {
            FilledTonalIconButton(onClick = { open = true }) { Icon(Icons.Default.Pause, "Stop before layer ${layer + 1}") }
        } else {
            FilledIconButton(onClick = { open = true }) { Icon(Icons.Default.Pause, "Change the stop before layer ${layer + 1}") }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                "Before layer ${layer + 1}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            if (here?.type != StopType.PAUSE) {
                DropdownMenuItem(
                    text = { Text("Pause the print") },
                    leadingIcon = { Icon(Icons.Default.Pause, null) },
                    onClick = { choose(StopType.PAUSE) },
                )
            }
            if (!vm.multiMaterial && here?.type != StopType.FILAMENT) {
                DropdownMenuItem(
                    text = { Text("Change the filament by hand") },
                    leadingIcon = { Icon(Icons.Default.SwapVert, null) },
                    onClick = { choose(StopType.FILAMENT) },
                )
            }
            if (vm.multiMaterial && vm.layerStops.oneExtruder) {
                val printing = vm.layerStops.slotBelow(here?.z ?: z, vm.modelSlots.first())
                for (slot in (1..vm.extruderCount).filter { it != printing && !(here?.type == StopType.SLOT && here.slot == it) }) {
                    DropdownMenuItem(
                        text = { Text("Go on with slot $slot") },
                        leadingIcon = { SlotDot(vm.slotColors.getOrElse(slot - 1) { "#808080" }) },
                        onClick = { choose(StopType.SLOT, slot) },
                    )
                }
            }
            if (here != null) {
                DropdownMenuItem(
                    text = { Text("Remove the stop") },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = {
                        open = false
                        vm.removeLayerStop(here)
                    },
                )
            }
        }
    }
}

/** A slot may have another filament by now. */
private fun SlicerViewModel.color(stop: LayerStop) =
    if (stop.type == StopType.SLOT) slotColors.getOrElse(stop.slot - 1) { stop.color } else stop.color

/** The stops of the plate: a touch goes to the layer, the cross takes the stop out. */
@Composable
fun LayerStopList(vm: SlicerViewModel, zs: List<Double>) {
    val stops = vm.layerStops.stops
    if (stops.isEmpty() || !vm.canStopAtLayers) return
    ElevatedCard(shape = corner(16.dp), modifier = Modifier.widthIn(max = 240.dp)) {
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            for (stop in stops) {
                val layer = LayerStops.layer(stop.z, zs)
                Row(
                    Modifier.clickable(enabled = layer != null) { vm.changeLayerRange(minOf(vm.layerRange.first, layer!!)..layer) }
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (stop.type == StopType.PAUSE) Icon(Icons.Default.Pause, null, Modifier.size(20.dp)) else SlotDot(vm.color(stop))
                    Column(Modifier.padding(start = 12.dp).weight(1f, fill = false)) {
                        Text(stop.title(), style = MaterialTheme.typography.labelLarge)
                        Text(
                            if (layer != null) "Before layer ${layer + 1}" else "Above the print",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.removeLayerStop(stop) }) {
                        Icon(Icons.Default.Close, "Remove the stop" + (layer?.let { " before layer ${it + 1}" } ?: ""), Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/** Dots beside the layer slider where the print stops. */
@Composable
fun LayerStopMarks(vm: SlicerViewModel, zs: List<Double>, modifier: Modifier) {
    val stops = vm.layerStops.stops
    if (stops.isEmpty() || !vm.canStopAtLayers || zs.size < 2) return
    val pause = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        // The slider's track stops short of its ends by about half a thumb.
        val inset = 10.dp.toPx()
        val track = size.height - 2 * inset
        for (stop in stops) {
            val layer = LayerStops.layer(stop.z, zs) ?: continue
            val y = size.height - inset - track * layer / (zs.size - 1)
            val color = if (stop.type == StopType.PAUSE) pause else parseHexColor(vm.color(stop))
            drawCircle(color, 4.dp.toPx(), Offset(size.width - 6.dp.toPx(), y))
        }
    }
}
