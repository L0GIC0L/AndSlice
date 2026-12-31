package io.github.l0gic0l.andslice.printers

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.l0gic0l.andslice.engine.SliceResult
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A spool of filament the user owns. The weights are of the filament alone, in grams. */
data class Spool(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** "#RRGGBB". */
    val color: String,
    /** The filament profile it is printed with. */
    val preset: String,
    val full: Double = 1000.0,
    val left: Double = full,
) {
    val share: Float get() = if (full > 0) (left / full).toFloat().coerceIn(0f, 1f) else 0f

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("color", color).put("preset", preset).put("full", full).put("left", left)

    companion object {
        fun fromJson(o: JSONObject) = Spool(
            o.optString("id").ifEmpty { UUID.randomUUID().toString() }, o.optString("name"), o.optString("color", "#808080"), o.optString("preset"),
            o.optDouble("full", 1000.0), o.optDouble("left", 1000.0),
        )
    }
}

/** What a print takes from a spool. */
data class SpoolUse(val spool: Spool, val grams: Double) {
    val after: Double get() = spool.left - grams
    val enough: Boolean get() = after >= 0
}

/** The spools, and which of them is in which slot of each printer. Kept in shared preferences. */
class Spools(context: Context) {
    private val prefs = context.getSharedPreferences("spools", Context.MODE_PRIVATE)

    var all by mutableStateOf(load()); private set
    /** Printer and 0-based slot, as "printer/slot", to the spool's id. */
    private var placed by mutableStateOf(loadPlaced())

    fun inSlot(printer: String, slot: Int): Spool? = placed[key(printer, slot)]?.let { id -> all.firstOrNull { it.id == id } }

    /** Adds a spool, or changes the one with the same id. */
    fun save(spool: Spool) {
        all = if (all.any { it.id == spool.id }) all.map { if (it.id == spool.id) spool else it } else all + spool
        store()
    }

    fun remove(id: String) {
        all = all.filter { it.id != id }
        placed = placed.filterValues { it != id }
        store()
    }

    /** Puts a spool into a slot, and out of the one it was in; null empties the slot. */
    fun place(printer: String, slot: Int, id: String?) {
        val others = placed.filterValues { it != id } - key(printer, slot)
        placed = if (id == null) others else others + (key(printer, slot) to id)
        store()
    }

    /** What the sliced plate takes from the spools in the printer's slots; slots without a spool are left out. */
    fun uses(printer: String, result: SliceResult): List<SpoolUse> {
        val slots = result.slots.map { it.extruder - 1 to it.grams }
            .ifEmpty { listOf((result.extrudersUsed.singleOrNull() ?: 1) - 1 to result.filamentGrams) }
        return slots.mapNotNull { (slot, grams) -> inSlot(printer, slot)?.let { SpoolUse(it, grams) } }
    }

    /** Takes a print's filament off its spools. */
    fun take(uses: List<SpoolUse>) {
        val grams = uses.associate { it.spool.id to it.grams }
        all = all.map { s -> grams[s.id]?.let { s.copy(left = (s.left - it).coerceAtLeast(0.0)) } ?: s }
        store()
    }

    /** Printers that differ only in their nozzle are the same one. */
    private fun key(printer: String, slot: Int) = printer.replace(NOZZLE, "").trim() + "/$slot"

    private fun store() = prefs.edit {
        putString(KEY_LIST, JSONArray(all.map { it.toJson() }).toString())
        putString(KEY_PLACED, JSONObject(placed).toString())
    }

    private fun load(): List<Spool> = prefs.getString(KEY_LIST, null)?.let { json ->
        val a = JSONArray(json)
        (0 until a.length()).map { Spool.fromJson(a.getJSONObject(it)) }
    }.orEmpty()

    private fun loadPlaced(): Map<String, String> = prefs.getString(KEY_PLACED, null)?.let { json ->
        val o = JSONObject(json)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.orEmpty()

    private companion object {
        const val KEY_LIST = "list"
        const val KEY_PLACED = "placed"
        val NOZZLE = Regex("""\s*\d+(\.\d+)?\s*(mm\s*)?nozzle""", RegexOption.IGNORE_CASE)
    }
}
