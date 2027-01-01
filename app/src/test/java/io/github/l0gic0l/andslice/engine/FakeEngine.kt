package io.github.l0gic0l.andslice.engine

import org.json.JSONArray
import org.json.JSONObject
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.io.File

/**
 * Stands in for libandslice.so, which is built for phones only: a Kobra 3 with a plate of [plate] objects, enough for
 * the screens around the 3D view. Whatever is not here answers with nothing.
 */
@Implements(NativeEngine::class)
class FakeEngine {
    @Implementation
    protected fun presetsJson(printer: String): String = JSONObject()
        .put("printer", PRINTER).put("printers", JSONArray(listOf(PRINTER)))
        .put("prints", JSONArray(listOf("0.20mm Standard @Kobra 3 0.4 nozzle", "0.12mm Fine @Kobra 3 0.4 nozzle", "0.28mm Draft @Kobra 3 0.4 nozzle")))
        .put("filaments", JSONArray(listOf("Anycubic PLA @Kobra 3", "Anycubic PETG @Kobra 3")))
        .put("default_print", "0.20mm Standard @Kobra 3 0.4 nozzle").put("default_filament", "Anycubic PLA @Kobra 3")
        .put("extruders", 4).put("variant", "0.4").toString()

    @Implementation
    protected fun configJson(printer: String, print: String, filaments: Array<String>): String = JSONObject(
        mapOf(
            "bed_shape" to "0x0,255x0,255x255,0x255", "fill_density" to "15%", "layer_height" to "0.2", "first_layer_height" to "0.2",
            "perimeters" to "2", "spiral_vase" to "0", "top_solid_layers" to "5", "bottom_solid_layers" to "4", "brim_width" to "0",
            "support_material" to "0", "temperature" to "210,210,210,210", "seam_position" to "aligned", "gcode_flavor" to "klipper",
            "extrusion_multiplier" to "0.98", "filament_type" to "PLA;PLA;PLA;PETG",
        ),
    ).toString()

    @Implementation
    protected fun optionDefsJson(): String {
        fun def(key: String, label: String, type: String, unit: String = "") = JSONObject()
            .put("key", key).put("label", label).put("full_label", label).put("type", type).put("sidetext", unit).put("mode", 0)
        val seam = def("seam_position", "Seam position", "enum")
            .put("enum", JSONArray(listOf("aligned" to "Aligned", "rear" to "Rear").map { JSONObject().put("value", it.first).put("label", it.second) }))
        return JSONObject()
            .put(
                "print",
                JSONArray(
                    listOf(
                        def("layer_height", "Layer height", "float", "mm"), def("first_layer_height", "First layer height", "float", "mm"),
                        def("perimeters", "Perimeters", "int"), def("spiral_vase", "Spiral vase", "bool"),
                        def("top_solid_layers", "Top solid layers", "int"), def("bottom_solid_layers", "Bottom solid layers", "int"),
                        seam, def("fill_density", "Fill density", "percent", "%"), def("brim_width", "Brim width", "float", "mm"),
                    ),
                ),
            )
            .put("filament", JSONArray(listOf(def("temperature", "Nozzle temperature", "int", "°C"))))
            .put("printer", JSONArray(listOf(def("bed_shape", "Bed shape", "string")))).toString()
    }

    @Implementation
    protected fun objectsJson(): String = JSONArray(
        plate.mapIndexed { i, name ->
            JSONObject().put("id", i + 1L).put("name", name).put("offset", JSONArray(listOf(100.0 + 40 * i, 120.0))).put("rotation", JSONArray(listOf(0.0, 0.0, 0.0)))
                .put("scale", JSONArray(listOf(1.0, 1.0, 1.0))).put("size", JSONArray(listOf(60.0, 31.0, 48.0))).put("triangles", 225_706).put("extruder", i + 1)
                .put("texts", JSONArray(texts.map { (part, t) -> JSONObject().put("id", part).put("text", t.first).put("sunk", t.second < 0) }))
        },
    ).toString()

    /** As the engine: a ray that looks up misses. */
    @Implementation
    protected fun putText(
        id: Long, previous: Long, points: FloatArray, sizes: IntArray, depth: Double, angle: Double, text: String, origin: FloatArray, dir: FloatArray,
    ): Long {
        if (dir[2] > 0) return 0
        texts.remove(previous)
        texts[++parts] = text to depth
        return parts
    }

    @Implementation
    protected fun removeText(id: Long, part: Long): Boolean = texts.remove(part) != null

    @Implementation
    protected fun addModel(path: String, name: String): String {
        plate = plate + name
        return JSONObject().put("ids", JSONArray(listOf(plate.size.toLong()))).toString()
    }

    @Implementation
    protected fun saveProject(path: String, printer: String, print: String, filaments: Array<String>, keys: Array<String>, values: Array<String>) =
        File(path).writeText(plate.joinToString("\n"))

    @Implementation
    protected fun openProject(path: String): String {
        plate = File(path).readLines()
        return """{"ids":[]}"""
    }

    @Implementation protected fun clearPlate() { plate = emptyList() }

    @Implementation protected fun wipeTowerPosition(): FloatArray = floatArrayOf(0f, 0f)

    @Implementation
    protected fun setLayerStops(heights: DoubleArray, types: Array<String>, extruders: IntArray, colors: Array<String>) {
        stops = JSONArray(heights.indices.map { i -> JSONObject().put("z", heights[i]).put("type", types[i]).put("extruder", extruders[i]).put("color", colors[i]) }).toString()
    }

    @Implementation protected fun layerStopsJson(): String = """{"stops":$stops,"one_extruder":${plate.size < 2}}"""

    @Implementation protected fun undoStateJson(): String = JSONObject().put("can_undo", plate.isNotEmpty()).toString()

    @Implementation protected fun checkPlate(overhangAngle: Float, supports: Boolean, autoSupports: Boolean): String = "[]"

    @Implementation protected fun objectSettingsJson(id: Long): String = "{}"

    @Implementation protected fun paintStateJson(): String = "{}"

    @Implementation protected fun previewInfoJson(): String = PREVIEW

    @Implementation
    protected fun slice(
        printer: String, print: String, filaments: Array<String>, keys: Array<String>, values: Array<String>, outputPath: String, listener: SliceListener?,
    ): String {
        val gcode = File(outputPath, "3DBenchy.gcode").apply { writeText("G28\n") }
        return JSONObject().put("ok", true).put("path", gcode.path).put("print_time", "1h 24m").put("print_time_s", 5040.0)
            .put("filament_mm", 9130.0).put("filament_g", 27.4).put("cost", 0.55)
            .put("layers", JSONArray(List(240) { 0.2 * (it + 1) })).put("layer_times", JSONArray(List(240) { 21.0 })).toString()
    }

    companion object {
        /** In place of loading the library. */
        @Implementation
        @JvmStatic
        protected fun __staticInitializer__() = ReflectionHelpers.setStaticField(NativeEngine::class.java, "INSTANCE", Shadow.newInstanceOf(NativeEngine::class.java))

        const val PRINTER = "Anycubic Kobra 3 0.4 nozzle"

        /** The names of the objects on the plate. */
        @Volatile var plate = emptyList<String>()

        /** The texts on the objects, by part: what they say and how far they stand out. */
        val texts = java.util.concurrent.ConcurrentSkipListMap<Long, Pair<String, Double>>()
        @Volatile private var parts = 100L

        /** The stops at layers, as the engine gives them. */
        @Volatile var stops = "[]"

        val PREVIEW = """{"loaded":true,"layers":240,"time":5040,"view_type":0,"roles":[
            {"id":1,"color":"#FFE64D","used":true,"time":900},{"id":2,"color":"#FF7D38","used":true,"time":1300},
            {"id":4,"color":"#B03029","used":true,"time":1500},{"id":5,"color":"#9654CC","used":true,"time":640},
            {"id":6,"color":"#F04040","used":true,"time":420},{"id":10,"color":"#00876E","used":true,"time":40}]}"""
    }
}
