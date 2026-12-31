package io.github.l0gic0l.andslice.engine

import org.json.JSONObject

/** What the printer does before it prints a layer; [id] is the engine's name for it. */
enum class StopType(val id: String) {
    /** Parks and waits, to drop in a magnet or a nut. */
    PAUSE("pause"),

    /** Parks and waits for another filament to be loaded by hand. */
    FILAMENT("filament"),

    /** Goes on with another slot. */
    SLOT("slot"),
}

/**
 * A stop before the layer at [z] mm, the first one at or above it. [slot] is where a [StopType.SLOT] goes on, and
 * [color] is that of the filament that prints from here on.
 */
data class LayerStop(val z: Double, val type: StopType, val slot: Int = 1, val color: String = "#808080")

/** The stops of the plate, lowest first. Slots can be switched only while [oneExtruder] prints all of it. */
data class LayerStops(val stops: List<LayerStop> = emptyList(), val oneExtruder: Boolean = true) {

    /** With [stop] in place of any other at its layer; the engine keeps one per layer. */
    fun with(stop: LayerStop): List<LayerStop> = (without(stop.z) + stop).sortedBy { it.z }

    fun without(z: Double): List<LayerStop> = stops.filterNot { it.at(z) }

    fun at(z: Double): LayerStop? = stops.firstOrNull { it.at(z) }

    /** The slot that prints just below [z], when the plate starts with [first]. */
    fun slotBelow(z: Double, first: Int): Int = stops.lastOrNull { it.type == StopType.SLOT && it.z < z - EPSILON }?.slot ?: first

    private fun LayerStop.at(other: Double) = kotlin.math.abs(z - other) < EPSILON

    companion object {
        private const val EPSILON = 1e-3

        /** The layer, counted from 0, that a stop at [z] comes before; null when the print ends below it. */
        fun layer(z: Double, layerZs: List<Double>): Int? = layerZs.indexOfFirst { it > z - EPSILON }.takeIf { it >= 0 }

        fun parse(json: String): LayerStops {
            val o = JSONObject(json)
            val a = o.optJSONArray("stops")
            return LayerStops(
                (0 until (a?.length() ?: 0)).mapNotNull { i ->
                    val s = a!!.getJSONObject(i)
                    val type = StopType.entries.firstOrNull { it.id == s.optString("type") } ?: return@mapNotNull null
                    LayerStop(s.getDouble("z"), type, s.optInt("extruder", 1), s.optString("color"))
                },
                o.optBoolean("one_extruder", true),
            )
        }
    }
}
