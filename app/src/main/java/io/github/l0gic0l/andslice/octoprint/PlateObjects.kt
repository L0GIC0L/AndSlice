package io.github.l0gic0l.andslice.octoprint

import org.json.JSONArray
import org.json.JSONObject

/** An object of the running print, as the printer knows it. */
data class PlateObject(
    /** The printer's own name, which its command needs. */
    val name: String,
    /** Its outline from above in mm; empty when the file does not say. */
    val outline: List<Pair<Float, Float>>,
    val skipped: Boolean,
    /** True while the printer is working on this one. */
    val current: Boolean,
) {
    /** "3DBENCHY_STL_ID_0_COPY_1" reads "3DBENCHY, copy 2". */
    val label: String
        get() {
            val match = SLICER_NAME.matchEntire(name) ?: return name.replace('_', ' ').trim()
            val (model, copy) = match.destructured
            val text = model.replace('_', ' ').trim()
            return if (copy == "0") text else "$text, copy ${copy.toInt() + 1}"
        }

    companion object {
        private val SLICER_NAME = Regex("""(.+?)(?:[_.](?:stl|3mf|obj|step|stp|amf))?[_ ]id[_:]+\d+[_ ]copy[_ ](\d{1,6})""", RegexOption.IGNORE_CASE)

        /** From Klipper's `exclude_object`. */
        fun fromKlipper(status: JSONObject): List<PlateObject> {
            val skipped = status.optJSONArray("excluded_objects").strings().toSet()
            val current = status.optString("current_object")
            val objects = status.optJSONArray("objects") ?: return emptyList()
            return (0 until objects.length()).mapNotNull { objects.optJSONObject(it) }.mapNotNull { o ->
                val name = o.optString("name").ifEmpty { return@mapNotNull null }
                val polygon = o.optJSONArray("polygon") ?: JSONArray()
                val outline = (0 until polygon.length()).mapNotNull { polygon.optJSONArray(it) }
                    .map { it.optDouble(0).toFloat() to it.optDouble(1).toFloat() }
                    .filter { (x, y) -> x.isFinite() && y.isFinite() }
                PlateObject(name, outline.takeIf { it.size > 2 }.orEmpty(), name in skipped, name == current)
            }
        }

        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { optString(it) }
    }
}
