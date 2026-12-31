package io.github.l0gic0l.andslice.octoprint

/** What can be changed while a print runs, on top of what was sliced. Null: the server does not say. */
data class PrintTuning(
    val speedPercent: Int? = null,
    val flowPercent: Int? = null,
    val fanPercent: Int? = null,
    /** Height added to every layer, in mm. */
    val zOffset: Double? = null,
)

/** One reading of both heaters. */
data class TemperatureSample(val timeMs: Long, val hotend: Temperature?, val bed: Temperature?)

/** A command that is stored on the server: a Klipper macro or one of OctoPrint's custom controls. */
data class PrinterMacro(val name: String, val script: String) {
    /** "LOAD_FILAMENT" reads "Load filament"; names with small letters stay as they are. */
    val label: String
        get() = if (name.any { it.isLowerCase() }) name else name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}

/**
 * Klipper's macros that are worth a button: not the hidden ones, those that start with "_", nor those that
 * replace a G-code command or belong to a print and have buttons of their own.
 */
internal fun macrosOf(objects: List<String>): List<PrinterMacro> = objects
    .filter { it.startsWith("gcode_macro ") }
    .map { it.removePrefix("gcode_macro ").trim() }
    .filter { it.isNotEmpty() && !it.startsWith("_") && it.uppercase() !in PRINT_MACROS && !GCODE_COMMAND.matches(it.uppercase()) }
    .map { PrinterMacro(it, it) }
    .sortedBy { it.label.lowercase() }

private val GCODE_COMMAND = Regex("""[GMT]\d+(\.\d+)?""")
private val PRINT_MACROS = setOf("PAUSE", "RESUME", "CANCEL_PRINT", "START_PRINT", "END_PRINT", "PRINT_START", "PRINT_END")
