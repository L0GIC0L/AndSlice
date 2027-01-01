package io.github.l0gic0l.andslice

import android.app.Application
import android.graphics.Bitmap
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.l0gic0l.andslice.engine.LayerStop
import io.github.l0gic0l.andslice.engine.LayerStops
import io.github.l0gic0l.andslice.engine.NativeEngine
import io.github.l0gic0l.andslice.engine.ObjectSettings
import io.github.l0gic0l.andslice.engine.ObjectText
import io.github.l0gic0l.andslice.engine.OptionDefs
import io.github.l0gic0l.andslice.engine.PaintBrush
import io.github.l0gic0l.andslice.engine.PaintMode
import io.github.l0gic0l.andslice.engine.PaintState
import io.github.l0gic0l.andslice.engine.PlateObject
import io.github.l0gic0l.andslice.engine.PresetLists
import io.github.l0gic0l.andslice.engine.PresetType
import io.github.l0gic0l.andslice.engine.PreviewInfo
import io.github.l0gic0l.andslice.engine.SliceResult
import io.github.l0gic0l.andslice.engine.StopType
import io.github.l0gic0l.andslice.engine.VIEW_TYPE_TOOL
import io.github.l0gic0l.andslice.octoprint.FilamentSlot
import io.github.l0gic0l.andslice.octoprint.FilamentSlots
import io.github.l0gic0l.andslice.printers.PrinterStore
import io.github.l0gic0l.andslice.printers.SavedPrinter
import io.github.l0gic0l.andslice.printers.Spool
import io.github.l0gic0l.andslice.printers.Spools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class ViewMode { Plate, Preview }

/** Files that wait for the user's choice before they go on the plate. */
sealed interface PendingImport {
    /** Models unpacked from zip archives; the user picks the ones to add. */
    data class Archive(val models: List<ModelFiles.Unpacked>) : PendingImport
    /** A project, while other objects are on the plate: open it in their place, or add its objects. */
    data class Project(val file: File) : PendingImport
}

class SlicerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("andslice", Context.MODE_PRIVATE)
    /** Bundles loaded in the engine, as asset paths; set on the engine's thread during start-up. */
    @Volatile private var loadedBundles: List<String> = BASE_BUNDLES
    /** Completed once the native engine has loaded the profiles; engine calls wait for it. */
    private val engineReady = CompletableDeferred<Unit>()
    /** The plate of the last session, saved a moment after every change. */
    private val autosaveFile = File(app.filesDir, "plate/plate.3mf")
    private var autosaveJob: Job? = null
    /** The plates kept to be printed again. Outside Android's backup, which takes nothing at all once an app has more than 25 MB. */
    val plates = SavedPlates(File(app.noBackupFilesDir, "plates"))
    /** Copies what the 3D view shows; set while there is one. */
    var pictureOfPlate: (suspend () -> Bitmap?)? = null
    /** Project files are written one at a time. */
    private val projectThread = Dispatchers.IO.limitedParallelism(1)

    var initError by mutableStateOf<String?>(null); private set
    var ready by mutableStateOf(false); private set

    var presets by mutableStateOf<PresetLists?>(null); private set
    var printer by mutableStateOf(""); private set
    var print by mutableStateOf(""); private set
    /** Filament preset of each extruder; the Kobra 3 Combo has one per ACE slot. */
    var filaments by mutableStateOf<List<String>>(emptyList()); private set
    /** Color of each filament slot, as #RRGGBB. */
    var slotColors by mutableStateOf<List<String>>(emptyList()); private set
    /** Wipe tower position (front left corner) on the bed, in mm. */
    var wipeTowerX by mutableFloatStateOf(0f); private set
    var wipeTowerY by mutableFloatStateOf(0f); private set
    /** Values of the selected presets, before overrides. */
    var config by mutableStateOf<Map<String, String>>(emptyMap()); private set
    /** User changes on top of the presets (key -> PrusaSlicer serialized value). */
    var overrides by mutableStateOf<Map<String, String>>(emptyMap()); private set
    var optionDefs by mutableStateOf<OptionDefs?>(null); private set

    var objects by mutableStateOf<List<PlateObject>>(emptyList()); private set
    var selectedId by mutableLongStateOf(-1L); private set
    var busyMessage by mutableStateOf<String?>(null); private set

    var slicing by mutableStateOf(false); private set
    var sliceProgress by mutableIntStateOf(0); private set
    var sliceStatus by mutableStateOf(""); private set
    var result by mutableStateOf<SliceResult?>(null); private set
    /** True when the plate or settings changed after the last slice. */
    var resultStale by mutableStateOf(false); private set

    var mode by mutableStateOf(ViewMode.Plate); private set
    var previewInfo by mutableStateOf(PreviewInfo.EMPTY); private set
    var layerRange by mutableStateOf(0..0); private set
    var moveFraction by mutableFloatStateOf(1f); private set
    var viewType by mutableIntStateOf(0); private set
    var showTravel by mutableStateOf(false); private set
    var layFaceMode by mutableStateOf(false); private set

    /** Bumped whenever the scene needs a redraw. */
    var renderTick by mutableIntStateOf(0); private set

    var message by mutableStateOf<String?>(null)

    val selectedObject: PlateObject? get() = objects.firstOrNull { it.id == selectedId }
    /** Filament of the first slot, which single-extruder printers use. */
    val filament: String get() = filaments.firstOrNull() ?: ""
    val extruderCount: Int get() = presets?.extruders ?: 1
    val multiMaterial: Boolean get() = extruderCount > 1

    init {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { initEngine(app) }
                ready = true
                engineReady.complete(Unit)
            } catch (t: Throwable) {
                initError = t.message ?: t.toString()
            }
        }
    }

    // ------------------------------------------------------------------ setup

    private fun initEngine(app: Application) {
        // Built-in bundles, then the vendor bundles of the saved printers.
        loadedBundles = (BASE_BUNDLES + PrinterStore.bundles(app)).distinct()
        // Imported files are copied here; the engine keeps what it needs in memory.
        File(app.cacheDir, "models").deleteRecursively()
        val dataDir = File(app.filesDir, "prusaslicer").apply { mkdirs() }
        val resources = File(app.filesDir, "resources").apply { mkdirs() }
        NativeEngine.init(dataDir.absolutePath, resources.absolutePath, bundleFiles(loadedBundles))

        val defs = OptionDefs.parse(NativeEngine.optionDefsJson())
        val savedOverrides = JSONObject(prefs.getString(KEY_OVERRIDES, "{}") ?: "{}")
        val restored = savedOverrides.keys().asSequence().associateWith { savedOverrides.getString(it) }

        // The active saved printer decides the printer profile.
        val store = PrinterStore.load(app)
        val savedPrinter = store.printers.firstOrNull { it.id == store.activeId }?.preset ?: ""
        var lists = PresetLists.parse(NativeEngine.presetsJson(savedPrinter))
        if (savedPrinter.isNotEmpty() && savedPrinter !in lists.printers) {
            lists = PresetLists.parse(NativeEngine.presetsJson(""))
        }
        val p = lists.printer
        val pr = prefs.getString(KEY_PRINT, "")?.takeIf { it in lists.prints } ?: lists.defaultPrint.ifEmpty { lists.prints.first() }
        val savedFilaments = prefs.getString(KEY_FILAMENTS, null)?.let { JSONArray(it).strings() }
            ?: listOfNotNull(prefs.getString(KEY_FILAMENT, null))
        val fi = fitSlots(savedFilaments.filter { it in lists.allFilaments }, lists.extruders, defaultFilament(lists))
        val savedColors = prefs.getString(KEY_COLORS, null)?.let { JSONArray(it).strings() } ?: emptyList()
        NativeEngine.setPrinter(p)
        val cfg = loadConfig(p, pr, fi)
        val colors = slotColorsFor(lists.extruders, savedColors, cfg)
        plates.load()
        val plate = restorePlate()
        val tower = NativeEngine.wipeTowerPosition()

        viewModelScope.launch {
            optionDefs = defs
            presets = lists
            printer = p
            print = pr
            filaments = fi
            slotColors = colors
            config = cfg
            overrides = restored
            objects = plate
            resetWipeTowerPosition()
            // The plate of the last session has its wipe tower where it was left.
            if (plate.isNotEmpty() && (tower[0] != 0f || tower[1] != 0f)) {
                wipeTowerX = tower[0]
                wipeTowerY = tower[1]
            }
            updateArrangeDistance()
            syncSlots()
            redraw()
        }
    }

    /** Copies bundles from the assets to files the engine can read; returns their paths. */
    private fun bundleFiles(bundles: List<String>): Array<String> = bundles.map { asset ->
        val file = File(getApplication<Application>().filesDir, asset)
        file.parentFile?.mkdirs()
        getApplication<Application>().assets.open(asset).use { input -> file.outputStream().use { input.copyTo(it) } }
        file.absolutePath
    }.toTypedArray()

    private fun defaultFilament(lists: PresetLists) =
        lists.defaultFilament.takeIf { it in lists.allFilaments } ?: lists.allFilaments.firstOrNull() ?: ""

    private fun loadConfig(printer: String, print: String, filaments: List<String>): Map<String, String> {
        val o = JSONObject(NativeEngine.configJson(printer, print, filaments.toTypedArray()))
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    /** One filament per extruder: keeps the chosen ones and repeats the last for new slots. */
    private fun fitSlots(chosen: List<String>, count: Int, fallback: String): List<String> =
        List(count) { i -> chosen.getOrNull(i) ?: chosen.lastOrNull() ?: fallback }

    /**
     * Slot colors: the saved ones, then distinct defaults for multi-material printers, or the
     * filament preset's color for a single extruder.
     */
    private fun slotColorsFor(count: Int, saved: List<String>, cfg: Map<String, String>): List<String> {
        val presetColor = cfg["filament_colour"]?.split(';')?.firstOrNull()?.trim('"')?.takeIf { it.startsWith("#") }
        return List(count) { i ->
            saved.getOrNull(i) ?: if (count == 1) presetColor ?: DEFAULT_SLOT_COLORS[0] else DEFAULT_SLOT_COLORS[i % DEFAULT_SLOT_COLORS.size]
        }
    }

    private fun savePresetSelection() {
        prefs.edit {
            putString(KEY_PRINTER, printer)
            putString(KEY_PRINT, print)
            putString(KEY_FILAMENTS, JSONArray(filaments).toString())
            putString(KEY_COLORS, JSONArray(slotColors).toString())
            putString(KEY_OVERRIDES, JSONObject(overrides).toString())
        }
    }

    fun redraw() {
        renderTick++
    }

    // ------------------------------------------------------------------ presets

    fun selectPrinter(name: String) = launchEngine { selectPrinterNow(name) }

    private suspend fun selectPrinterNow(name: String) {
        val lists = PresetLists.parse(NativeEngine.presetsJson(name))
        NativeEngine.setPrinter(name)
        val newPrint = print.takeIf { it in lists.prints } ?: lists.defaultPrint.ifEmpty { lists.prints.first() }
        val newFilaments = fitSlots(filaments.filter { it in lists.allFilaments }, lists.extruders, defaultFilament(lists))
        val cfg = loadConfig(name, newPrint, newFilaments)
        val colors = slotColorsFor(lists.extruders, if (lists.extruders == extruderCount) slotColors else emptyList(), cfg)
        val objs = PlateObject.parseList(NativeEngine.objectsJson())
        withContext(Dispatchers.Main) {
            val bedChanged = config["bed_shape"] != cfg["bed_shape"]
            presets = lists
            printer = name
            print = newPrint
            filaments = newFilaments
            slotColors = colors
            config = cfg
            objects = objs
            if (objs.isEmpty()) openPlate = null
            if (bedChanged) resetWipeTowerPosition()
            dropOverrides(PresetType.Printer)
            settingsChanged()
        }
    }

    fun selectPrint(name: String) = changePresets(print = name, reset = PresetType.Print)

    // ------------------------------------------------------------------ printers and profiles

    /** Loads a vendor bundle into the engine unless it is loaded already (this can take a few seconds). */
    private suspend fun ensureBundle(bundle: String) {
        if (bundle.isEmpty() || bundle in loadedBundles) return
        withContext(Dispatchers.Main) { busyMessage = "Loading printer profiles…" }
        try {
            val bundles = loadedBundles + bundle
            NativeEngine.loadProfiles(bundleFiles(bundles))
            loadedBundles = bundles
        } finally {
            withContext(Dispatchers.Main) { busyMessage = null }
        }
    }

    /** Slices for [printer]: loads its vendor profiles when needed and selects its preset. */
    fun useSavedPrinter(printer: SavedPrinter) = launchEngine {
        ensureBundle(printer.bundle)
        if (printer.preset != this.printer || presets?.printer != printer.preset) selectPrinterNow(printer.preset)
    }

    /** The printer preset of a vendor's model and nozzle, loading the vendor's profiles first. */
    suspend fun findPrinterPreset(bundle: String, model: String, variant: String): String {
        engineReady.await()
        return withContext(Dispatchers.Default) {
            ensureBundle(bundle)
            NativeEngine.printerForModel(model, variant)
        }
    }

    /** Saves a printer without a vendor profile as a user printer preset; returns its name. */
    suspend fun createCustomPrinter(name: String, settings: Map<String, String>): String {
        engineReady.await()
        return withContext(Dispatchers.Default) {
            val keys = settings.keys.toTypedArray()
            NativeEngine.savePreset(
                "printer", name, CUSTOM_PRINTER_BASE, CUSTOM_PRINT, arrayOf(CUSTOM_FILAMENT),
                keys, keys.map { settings.getValue(it) }.toTypedArray(),
            )
        }
    }

    /**
     * Saves the selected [type] profile with the changes made to it as the user profile [name],
     * then uses it. Returns the name; for a printer profile the caller updates its saved printer.
     */
    suspend fun saveUserPreset(type: PresetType, name: String): String {
        engineReady.await()
        val defs = optionDefs ?: error("Profiles are not loaded yet.")
        val own = overrides.filterKeys { defs.typeOf(it) == type }
        val saved = withContext(Dispatchers.Default) {
            NativeEngine.savePreset(
                type.name.lowercase(), name, printer, print, filaments.toTypedArray(),
                own.keys.toTypedArray(), own.values.toTypedArray(),
            )
        }
        overrides = overrides - own.keys
        when (type) {
            PresetType.Print -> changePresets(print = saved, reset = PresetType.Print)
            PresetType.Filament -> changePresets(filaments = filaments.toMutableList().also { it[0] = saved }, reset = PresetType.Filament)
            PresetType.Printer -> Unit // the saved printer switches to it
        }
        refreshPresetLists()
        return saved
    }

    /** Deletes one of the user's own profiles; selections fall back to the defaults. */
    fun deleteUserPreset(type: PresetType, name: String) = launchEngine {
        NativeEngine.deletePreset(type.name.lowercase(), name)
        val lists = PresetLists.parse(NativeEngine.presetsJson(printer))
        withContext(Dispatchers.Main) {
            presets = lists
            message = "Deleted \"$name\"."
        }
        when (type) {
            PresetType.Print -> if (print == name) changePresets(print = lists.defaultPrint.ifEmpty { lists.prints.first() }, reset = type)
            PresetType.Filament -> if (name in filaments) {
                changePresets(filaments = filaments.map { if (it == name) defaultFilament(lists) else it }, reset = type)
            }
            PresetType.Printer -> Unit
        }
    }

    private fun refreshPresetLists() = launchEngine {
        val lists = PresetLists.parse(NativeEngine.presetsJson(printer))
        withContext(Dispatchers.Main) { presets = lists }
    }

    /** Picks the filament preset of one slot (0-based). */
    fun selectFilament(slot: Int, name: String) =
        changePresets(filaments = filaments.toMutableList().also { if (slot in it.indices) it[slot] = name }, reset = PresetType.Filament)

    fun setSlotColor(slot: Int, color: String) {
        if (slot !in slotColors.indices) return
        slotColors = slotColors.toMutableList().also { it[slot] = color }
        settingsChanged()
        syncSlots()
    }

    // ------------------------------------------------------------------ spools

    val spools = Spools(app)
    /** True once the sliced plate was taken off its spools. */
    var spoolsCounted by mutableStateOf(false); private set

    /** A spool of what is set for a slot. */
    fun newSpool(slot: Int): Spool {
        val preset = filaments.getOrElse(slot) { "" }
        return Spool(name = preset.substringBefore(" @").removePrefix("Generic ").ifEmpty { "Filament" }, color = slotColors.getOrElse(slot) { "#808080" }, preset = preset)
    }

    /** Puts a spool into a slot, which takes on its color and profile; null leaves the slot without one. */
    fun useSpool(slot: Int, spool: Spool?) {
        spools.place(printer, slot, spool?.id)
        if (spool == null) return
        if (slotColors.getOrNull(slot) != spool.color) setSlotColor(slot, spool.color)
        if (spool.preset != filaments.getOrNull(slot) && presets?.allFilaments?.contains(spool.preset) == true) selectFilament(slot, spool.preset)
    }

    /** Takes the sliced plate's filament off the spools in the slots. */
    fun countPrint() {
        val uses = result?.let { spools.uses(printer, it) }.orEmpty()
        if (uses.isEmpty()) return
        spools.take(uses)
        spoolsCounted = true
    }

    private fun changePresets(print: String = this.print, filaments: List<String> = this.filaments, reset: PresetType) = launchEngine {
        val cfg = loadConfig(printer, print, filaments)
        withContext(Dispatchers.Main) {
            this@SlicerViewModel.print = print
            this@SlicerViewModel.filaments = filaments
            config = cfg
            dropOverrides(reset)
            settingsChanged()
        }
    }

    /**
     * Overrides belong to a preset type; picking another preset of that type discards them,
     * except the quick settings, which are choices about the model rather than the profile.
     */
    private fun dropOverrides(type: PresetType) {
        val defs = optionDefs ?: return
        val kept = overrides.filterKeys { it in QUICK_SETTINGS || defs.typeOf(it) != type }
        if (kept.size != overrides.size) {
            overrides = kept
            message = "Your ${type.name.lowercase()} setting changes were reset for the new profile."
        }
    }

    fun value(key: String): String? = overrides[key] ?: config[key]

    fun setOverride(key: String, value: String) {
        overrides = if (config[key] == value) overrides - key else overrides + (key to value)
        settingsChanged()
    }

    fun resetOverride(key: String) {
        overrides = overrides - key
        settingsChanged()
    }

    // ------------------------------------------------------------------ easy-to-remove supports

    /** Material type of each filament slot (PrusaSlicer's filament_type), such as PLA or PETG. */
    val slotTypes: List<String>
        get() = value("filament_type")?.let(ModelFiles::parseStrings).orEmpty()

    /** 1-based slots the objects on the plate print with; slot 1 for an empty plate. */
    val modelSlots: Set<Int>
        get() = objects.flatMap { it.extruders }.map { it.coerceIn(1, extruderCount) }.toSet().ifEmpty { setOf(1) }

    /** Slot of the supports' top layers, or 0 when they print with the rest of the supports. */
    val supportInterfaceSlot: Int
        get() = SupportInterface.slot(value(SupportInterface.EXTRUDER))

    /** Prints the top [layers] layers of the supports in [slot], ready to peel off (see [SupportInterface]). */
    fun setSupportInterface(slot: Int, layers: Int) {
        var changed = overrides
        for ((key, v) in SupportInterface.overrides(slot, layers)) {
            changed = if (config[key] == v) changed - key else changed + (key to v)
        }
        overrides = changed
        settingsChanged()
    }

    /** Back to the profile's support interface. */
    fun clearSupportInterface() {
        overrides = overrides - SupportInterface.KEYS.toSet()
        settingsChanged()
    }

    fun resetAllOverrides() {
        overrides = emptyMap()
        settingsChanged()
    }

    private fun settingsChanged() {
        savePresetSelection()
        updateArrangeDistance()
        syncSlots()
        if (result != null) resultStale = true
        scheduleCheck()
    }

    // ------------------------------------------------------------------ filament slots

    /** Extruders the plate uses, supports included; painted objects may use any of them. */
    val usedExtruders: Set<Int>
        get() = when {
            objects.isEmpty() -> emptySet()
            objects.any { it.painted } -> (1..extruderCount).toSet()
            else -> objects.flatMap { it.extruders }.map { it.coerceIn(1, extruderCount) }.toSet() + supportExtruders() + stopExtruders()
        }

    /** Slots the print goes on with at a layer. */
    private fun stopExtruders(): Set<Int> =
        if (!canStopAtLayers || !layerStops.oneExtruder) emptySet()
        else layerStops.stops.filter { it.type == StopType.SLOT && it.slot <= extruderCount }.map { it.slot }.toSet()

    /** Slots the supports are set to print with; 0 (the filament loaded at each layer) adds none. */
    private fun supportExtruders(): Set<Int> =
        if (value("support_material") != "1") emptySet()
        else SUPPORT_SLOT_KEYS.mapNotNull { value(it)?.toIntOrNull() }.filter { it in 1..extruderCount }.toSet()

    /** PrusaSlicer prints a wipe tower when it is enabled and the plate uses more than one filament. */
    val wipeTowerVisible: Boolean
        get() = multiMaterial && value("wipe_tower") == "1" && usedExtruders.size > 1

    /** Wipe tower {x, y, width, depth, brim, height} in mm. */
    private fun wipeTowerShape(): FloatArray {
        val width = value("wipe_tower_width")?.toFloatOrNull() ?: 60f
        val brim = value("wipe_tower_brim_width")?.toFloatOrNull() ?: 2f
        // Like PrusaSlicer's estimate before slicing: the purge volume spread over 0.2 mm layers.
        val purge = (value("multimaterial_purging")?.toFloatOrNull() ?: 140f).coerceAtLeast(15f)
        val estimate = usedExtruders.size * purge / 0.2f / width.coerceAtLeast(1f)
        // The last slice knows the real depth, which beats the estimate even after small changes.
        val depth = result?.wipeTowerDepth?.takeIf { it > 0 }?.toFloat() ?: estimate
        val height = objects.maxOfOrNull { it.size[2] }?.toFloat() ?: 0f
        return floatArrayOf(wipeTowerX, wipeTowerY, width, depth, brim, height)
    }

    /** Box of the wipe tower for touch handling: {x, y, width, depth, height}. */
    fun wipeTowerFootprint(): FloatArray = wipeTowerShape().let { floatArrayOf(it[0], it[1], it[2], it[3], it[5]) }

    /** Sends the wipe tower to the engine. */
    private fun syncSlots() {
        if (presets == null) return
        val visible = wipeTowerVisible
        val tower = wipeTowerShape()
        launchEngine {
            NativeEngine.setWipeTower(visible, tower)
            withContext(Dispatchers.Main) { redraw() }
        }
    }

    /** Puts the wipe tower in the back right corner of the bed. */
    private fun resetWipeTowerPosition() {
        val pts = config["bed_shape"]?.split(',')?.mapNotNull { p ->
            p.split('x').takeIf { it.size == 2 }?.let { (x, y) -> x.toFloatOrNull()?.let { fx -> y.toFloatOrNull()?.let { fx to it } } }
        }.orEmpty()
        val maxX = pts.maxOfOrNull { it.first } ?: 255f
        val maxY = pts.maxOfOrNull { it.second } ?: 255f
        val width = value("wipe_tower_width")?.toFloatOrNull() ?: 60f
        wipeTowerX = maxX - width - 20f
        wipeTowerY = maxY - 40f
    }

    /**
     * Uses what the printer's ACE holds: each loaded slot's color, and the filament profile that fits
     * its filament. Slots without a fitting profile keep theirs.
     */
    fun applyPrinterSlots(slots: List<FilamentSlot>) {
        val lists = presets ?: return
        val newFilaments = filaments.toMutableList()
        val newColors = slotColors.toMutableList()
        for (slot in slots) {
            if (!slot.loaded || slot.index !in newFilaments.indices) continue
            FilamentSlots.matchPreset(slot, lists.allFilaments)?.let { newFilaments[slot.index] = it }
            slot.color?.let { if (slot.index in newColors.indices) newColors[slot.index] = it }
        }
        slotColors = newColors
        if (newFilaments != filaments) {
            changePresets(filaments = newFilaments, reset = PresetType.Filament)
        } else {
            settingsChanged()
            syncSlots()
        }
    }

    /** Assigns a filament slot (1-based) to the whole object, or to one part when [part] >= 0. */
    fun setObjectExtruder(id: Long, part: Int, extruder: Int) = plateChange {
        NativeEngine.setExtruder(id, part, extruder)
        refreshObjects()
    }

    /** Live update while dragging the wipe tower. */
    fun dragWipeTower(x: Float, y: Float, done: Boolean) {
        wipeTowerX = x
        wipeTowerY = y
        if (done && result != null) resultStale = true
        syncSlots()
    }

    /** Keeps brims of neighbouring objects from touching when arranging. */
    private fun updateArrangeDistance() {
        val brim = value("brim_width")?.toFloatOrNull() ?: 0f
        NativeEngine.setArrangeDistance(6f + 2f * brim)
    }

    // ------------------------------------------------------------------ plate

    /** Counts imports and test prints, so the app can show the plate they land on. */
    var plateRequests by mutableIntStateOf(0); private set

    /** Models, zip archives of models and projects opened with, shared to or imported into the app. */
    fun importModels(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        plateRequests++
        launchEngine("Loading model…") {
            addFiles(uris.map { copyToCache(context, it) })
        }
    }

    /** Adds files on this device: a project on an empty plate opens with its settings, archives are unpacked. */
    fun importFiles(files: List<File>) {
        plateRequests++
        launchEngine("Loading model…") { addFiles(files) }
    }

    private suspend fun addFiles(files: List<File>) {
        files.singleOrNull()?.takeIf { ModelFiles.isProject(it) }?.let { project ->
            if (objects.isEmpty()) openProjectFile(project) else withContext(Dispatchers.Main) { pendingImport = PendingImport.Project(project) }
            return
        }
        val unpacked = mutableListOf<ModelFiles.Unpacked>()
        val models = mutableListOf<File>()
        for (file in files) {
            if (!ModelFiles.isArchive(file.name)) {
                models += file
                continue
            }
            val found = ModelFiles.extractModels(file, File(file.parentFile, file.nameWithoutExtension))
            if (found.isEmpty()) withContext(Dispatchers.Main) { message = "${file.name} has no STL, 3MF or OBJ files in it." }
            unpacked += found
        }
        // A single model goes straight on the plate; from several the user picks.
        if (unpacked.size == 1) models += unpacked.single().file
        addModelFiles(models)
        if (unpacked.size > 1) withContext(Dispatchers.Main) { pendingImport = PendingImport.Archive(unpacked) }
    }

    private suspend fun addModelFiles(files: List<File>) {
        if (files.isEmpty()) return
        NativeEngine.pushUndo()
        var lastIds: List<Long> = emptyList()
        for (file in files) {
            val json = JSONObject(NativeEngine.addModel(file.absolutePath, file.nameWithoutExtension))
            val ids = json.getJSONArray("ids")
            lastIds = (0 until ids.length()).map { ids.getLong(it) }
        }
        refreshObjects()
        lastIds.lastOrNull()?.let { selectOnEngine(it) }
    }

    var pendingImport by mutableStateOf<PendingImport?>(null); private set

    /** Adds the models picked from an archive. */
    fun addUnpacked(models: List<ModelFiles.Unpacked>) {
        pendingImport = null
        launchEngine("Loading model…") { addModelFiles(models.map { it.file }) }
    }

    /** Opens the waiting project in place of the plate, or adds its objects to the plate. */
    fun openPendingProject(replacePlate: Boolean) {
        val project = (pendingImport as? PendingImport.Project)?.file ?: return
        pendingImport = null
        launchEngine("Loading model…") { if (replacePlate) openProjectFile(project) else addModelFiles(listOf(project)) }
    }

    fun dismissImport() {
        pendingImport = null
    }

    /** Copies a document to the cache, where the engine can read it. */
    private fun copyToCache(context: Context, uri: Uri): File {
        val name = displayName(context, uri)
        val dir = File(context.cacheDir, "models/${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(dir, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { input.copyTo(it) }
        } ?: throw IllegalStateException("Cannot open $name")
        return file
    }

    private fun displayName(context: Context, uri: Uri): String {
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
        val base = (name ?: uri.lastPathSegment ?: "model").substringAfterLast('/')
        if (ModelFiles.isModel(base) || ModelFiles.isArchive(base)) return base
        // Some file managers drop the extension; fall back on the MIME type.
        val mime = context.contentResolver.getType(uri) ?: ""
        val guessed = when {
            "3mf" in mime || "3dmanufacturing" in mime -> "3mf"
            "obj" in mime -> "obj"
            "zip" in mime -> "zip"
            else -> "stl"
        }
        return "$base.$guessed"
    }

    // ------------------------------------------------------------------ downloads

    /** The model download in progress: its name and 0..1, or -1 while the size is unknown. */
    var download by mutableStateOf<Pair<String, Float>?>(null); private set

    /** Downloads a model the browser was asked to save, keeps it in Downloads and puts it on the plate. */
    fun downloadModel(context: Context, request: DownloadRequest) = receiveModel(context, request.fileName) { dir ->
        var reported = -2f
        ModelDownloads.download(request, dir) { p ->
            // A few updates per second are plenty for a progress bar.
            if (p < 0f || p - reported >= 0.01f) {
                reported = p
                viewModelScope.launch { download = download?.copy(second = p) }
            }
        }
    }

    /** A download a page made itself (a blob), as bytes. */
    fun receiveDownload(context: Context, fileName: String, bytes: ByteArray) =
        receiveModel(context, fileName) { dir -> ModelDownloads.saveBytes(bytes, fileName, dir) }

    private fun receiveModel(context: Context, name: String, fetch: (File) -> File) {
        if (download != null) {
            message = "Wait until ${download?.first} has downloaded."
            return
        }
        download = name to -1f
        val app = context.applicationContext
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { fetch(ModelDownloads.newDir(app)) }
                val kept = withContext(Dispatchers.IO) { ModelDownloads.keep(app, file) }
                download = null
                message = "Downloaded ${file.name}" + (kept?.let { " to $it" } ?: "") + "."
                importFiles(listOf(file))
            } catch (e: Exception) {
                download = null
                message = "Download failed: ${e.message ?: e.toString()}"
            }
        }
    }

    // ------------------------------------------------------------------ projects

    /** File name for saving the plate as a project. */
    val projectName: String
        get() = (objects.firstOrNull()?.name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "plate") + ".3mf"

    /** The settings that go with the plate into slicing and projects: overrides, and the slot colors as filament colors. */
    private fun plateSettings(): Map<String, String> = overrides + ("filament_colour" to slotColors.joinToString(";"))

    private fun saveProjectTo(file: File) {
        val settings = plateSettings()
        val keys = settings.keys.toTypedArray()
        NativeEngine.saveProject(
            file.absolutePath, printer, print, filaments.toTypedArray(), keys, keys.map { settings.getValue(it) }.toTypedArray(),
        )
    }

    /** Saves the plate, its painting and the settings as a 3MF project that PrusaSlicer opens too. */
    fun saveProject(context: Context, uri: Uri) = launchEngine("Saving project…", projectThread) {
        val temp = File(context.cacheDir, "project.3mf")
        try {
            saveProjectTo(temp)
            context.contentResolver.openOutputStream(uri, "wt")?.use { out -> temp.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("Cannot write the project file.")
        } finally {
            temp.delete()
        }
        withContext(Dispatchers.Main) { message = "Project saved." }
    }

    /** The name of the saved plate that is on the plate, or null. */
    private var openPlate by mutableStateOf<String?>(null)

    /** The name to keep the plate under, unless the user has a better one. */
    val plateName: String
        get() = openPlate ?: projectName.removeSuffix(".3mf")

    /** Keeps the plate with its settings and a picture, in place of a saved one of that name. */
    fun keepPlate(name: String) = launchEngine("Saving plate…", projectThread) {
        val picture = withContext(Dispatchers.Main) { pictureOfPlate?.invoke() }
        plates.save(name, printer, objects.size, picture) { saveProjectTo(it) }
        withContext(Dispatchers.Main) {
            openPlate = name.trim()
            message = "${name.trim()} is under Saved plates."
        }
    }

    /** Puts a saved plate on the plate in place of what is there, and slices it when [slice] says so. */
    fun openPlate(context: Context, plate: SavedPlate, slice: Boolean) = launchEngine("Opening plate…") {
        openProjectFile(plate.project, plate.name)
        withContext(Dispatchers.Main) {
            openPlate = plate.name
            if (slice) slice(context)
        }
    }

    fun renamePlate(plate: SavedPlate, name: String) = launchEngine(dispatcher = projectThread) {
        plates.rename(plate, name)
        withContext(Dispatchers.Main) { if (openPlate == plate.name) openPlate = name.trim() }
    }

    fun deletePlate(plate: SavedPlate) = launchEngine(dispatcher = projectThread) { plates.delete(plate) }

    /** Replaces the plate with a 3MF project; its settings come along when it is for this printer. */
    fun openProject(context: Context, uri: Uri) = launchEngine("Opening project…") {
        openProjectFile(copyToCache(context, uri))
    }

    private suspend fun openProjectFile(file: File, name: String = file.nameWithoutExtension) {
        NativeEngine.pushUndo()
        val json = JSONObject(NativeEngine.openProject(file.absolutePath))
        NativeEngine.clearPreview()
        withContext(Dispatchers.Main) {
            result = null
            mode = ViewMode.Plate
            transformOpen = false
            layFaceMode = false
            openPlate = null
        }
        val project = json.optJSONObject("config")?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
        if (project != null) applyProjectSettings(project, name) else withContext(Dispatchers.Main) { message = "Opened $name." }
        refreshObjects()
    }

    /**
     * Uses the profiles and setting changes of a project made for the selected printer. A project
     * for another printer keeps the current settings, which are the ones this printer prints with.
     */
    private suspend fun applyProjectSettings(project: Map<String, String>, name: String) {
        val lists = presets ?: return
        val projectPrinter = ModelFiles.parseStrings(project["printer_settings_id"].orEmpty()).firstOrNull().orEmpty()
        if (projectPrinter != printer) {
            withContext(Dispatchers.Main) {
                message = "Opened $name. It was set up for ${projectPrinter.ifEmpty { "another printer" }}, so your current settings apply."
            }
            return
        }
        val newPrint = ModelFiles.parseStrings(project["print_settings_id"].orEmpty()).firstOrNull()?.takeIf { it in lists.prints } ?: print
        val projectFilaments = ModelFiles.parseStrings(project["filament_settings_id"].orEmpty())
        val newFilaments = List(lists.extruders) { i ->
            projectFilaments.getOrNull(i)?.takeIf { it in lists.allFilaments } ?: filaments.getOrElse(i) { defaultFilament(lists) }
        }
        val cfg = loadConfig(printer, newPrint, newFilaments)
        val defs = optionDefs
        val restored = ModelFiles.projectOverrides(project, cfg) { defs?.typeOf(it) != null }
        val colors = ModelFiles.parseStrings(project["filament_colour"].orEmpty()).filter { it.startsWith("#") }
        withContext(Dispatchers.Main) {
            print = newPrint
            filaments = newFilaments
            config = cfg
            overrides = restored
            if (colors.size >= lists.extruders) slotColors = colors.take(lists.extruders)
            settingsChanged()
            message = "Opened $name" + if (restored.isEmpty()) "." else " with its ${restored.size} changed settings."
        }
    }

    /** Puts the plate of the last session back; a file that does not load is dropped. */
    /** App settings → Save the plate between sessions. */
    private val autosaveEnabled: Boolean
        get() = getApplication<Application>().getSharedPreferences(PreferencesViewModel.PREFS, Context.MODE_PRIVATE)
            .getBoolean(PreferencesViewModel.KEY_AUTOSAVE_PLATE, true)

    private fun restorePlate(): List<PlateObject> {
        if (!autosaveEnabled) autosaveFile.delete()
        if (!autosaveFile.exists()) return emptyList()
        return try {
            NativeEngine.openProject(autosaveFile.absolutePath)
            PlateObject.parseList(NativeEngine.objectsJson())
        } catch (e: Exception) {
            Log.w(TAG, "Dropping the saved plate", e)
            autosaveFile.delete()
            emptyList()
        }
    }

    /** Saves the plate a moment after it changed, so that it is there again next time. */
    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(AUTOSAVE_DELAY_MS)
            autosave()
        }
    }

    /** Saves a pending change right away, e.g. when the app goes to the background. */
    fun flushAutosave() {
        if (autosaveJob?.isActive != true) return
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch { autosave() }
    }

    private suspend fun autosave() {
        val empty = objects.isEmpty() || !autosaveEnabled
        withContext(projectThread) {
            try {
                if (empty) {
                    autosaveFile.delete()
                } else {
                    autosaveFile.parentFile?.mkdirs()
                    saveProjectTo(autosaveFile)
                }
            } catch (e: Exception) {
                // Not worth interrupting the user; the next change tries again.
                Log.w(TAG, "Saving the plate failed", e)
            }
        }
    }

    private suspend fun refreshObjects() {
        val stops = LayerStops.parse(NativeEngine.layerStopsJson())
        val objs = PlateObject.parseList(NativeEngine.objectsJson())
        val history = JSONObject(NativeEngine.undoStateJson())
        // Placing new objects and arranging move the wipe tower along with them.
        val tower = NativeEngine.wipeTowerPosition()
        withContext(Dispatchers.Main) {
            objects = objs
            layerStops = stops
            canUndo = history.optBoolean("can_undo")
            canRedo = history.optBoolean("can_redo")
            if (wipeTowerVisible) {
                wipeTowerX = tower[0]
                wipeTowerY = tower[1]
            }
            if (objs.none { it.id == selectedId }) {
                selectedId = -1
                if (cutOpen) openCut(false)
                textOpen = false
                // The engine ends the paint session of a removed object.
                paintMode = null
            }
            // Undone or removed: the next one is a new text.
            if (textPart != 0L && selectedObject?.texts?.none { it.id == textPart } != false) leaveText()
            if (result != null) resultStale = true
            syncSlots()
            redraw()
            scheduleAutosave()
            scheduleCheck()
        }
    }

    private suspend fun selectOnEngine(id: Long) {
        NativeEngine.select(id)
        withContext(Dispatchers.Main) {
            selectedId = id
            redraw()
        }
    }

    fun select(id: Long) {
        if (mode == ViewMode.Preview) return
        if (id != selectedId) {
            stopPainting()
            transformOpen = false
            objectSettingsOpen = false
            openText(false)
            if (cutOpen) openCut(false)
        }
        selectedId = id
        NativeEngine.select(id)
        redraw()
    }

    fun onTap(id: Long, origin: FloatArray, dir: FloatArray) {
        if (textOpen && selectedId >= 0) {
            textAt = TextPlace(origin.copyOf(), dir.copyOf())
            putText(tapped = true)
            return
        }
        if (layFaceMode && selectedId >= 0) {
            val target = selectedId
            layFaceMode = false
            plateChange {
                if (!NativeEngine.layOnFace(target, origin, dir)) {
                    withContext(Dispatchers.Main) { message = "Tap a face of the selected object." }
                }
                refreshObjects()
            }
            return
        }
        select(id)
    }

    fun toggleLayFaceMode() {
        openText(false)
        layFaceMode = !layFaceMode && selectedId >= 0
        if (layFaceMode) message = "Tap the face that should rest on the bed."
    }

    /** A drag is under way and undo has the plate from before it. */
    private var dragging = false

    /** Live update while dragging; the object list is refreshed when the finger lifts. */
    fun dragObject(id: Long, x: Double, y: Double, done: Boolean) {
        val obj = objects.firstOrNull { it.id == id } ?: return
        if (!dragging) {
            NativeEngine.pushUndo()
            dragging = true
        }
        NativeEngine.setTransform(id, obj.transform(x = x, y = y))
        if (done) {
            dragging = false
            launchEngine { refreshObjects() }
        }
        redraw()
    }

    fun setTransform(id: Long, t: DoubleArray) = plateChange {
        NativeEngine.setTransform(id, t)
        refreshObjects()
    }

    fun rotateSelected(axis: Int, degrees: Double) {
        val obj = selectedObject ?: return
        val r = obj.rotation.toMutableList()
        r[axis] = (r[axis] + degrees) % 360.0
        setTransform(obj.id, obj.transform(rx = r[0], ry = r[1], rz = r[2]))
    }

    /** The move, rotate and scale panel is open for the selected object. */
    var transformOpen by mutableStateOf(false)

    // ------------------------------------------------------------------ printability

    /** What the last check of the plate found, per object. */
    var plateChecks by mutableStateOf<List<ObjectCheck>>(emptyList()); private set
    private var checkJob: Job? = null

    private val automaticSupports: Boolean
        get() = value("support_material") == "1" && value("support_material_auto") != "0"
    private val hasBrim: Boolean
        get() = (value("brim_width")?.toDoubleOrNull() ?: 0.0) > 0.0
    /** The slicer adds material under steep overhangs (patches/0006). */
    private val overhangsPrintable: Boolean
        get() = value("make_overhang_printable") == "1"

    /** Overhang angle supports start at; PrusaSlicer's automatic threshold (0) is about 45°. */
    private val overhangThreshold: Int
        get() = value("support_material_threshold")?.toIntOrNull()?.takeIf { it > 0 } ?: 45

    /** What may keep the print from printing well: from the plate check, and from the last slice while it is current. */
    val printIssues: List<PrintIssue>
        get() {
            val checks = plateChecks.filter { c -> objects.any { it.id == c.id } }
            val plate = Printability.plateIssues(checks, automaticSupports, hasBrim, overhangThreshold, overhangsPrintable)
            val slice = result?.takeIf { !resultStale }?.let { Printability.sliceIssues(it.warnings, automaticSupports, hasBrim, overhangsPrintable) }
            return plate + slice.orEmpty()
        }

    /** Checks the plate once a burst of changes (a drag, typing a value) has settled. */
    private fun scheduleCheck() {
        checkJob?.cancel()
        val angle = overhangThreshold.toFloat()
        val supports = value("support_material") == "1"
        val everywhere = value("support_material_auto") != "0"
        checkJob = viewModelScope.launch {
            delay(400)
            try {
                engineReady.await()
                val checks = withContext(Dispatchers.Default) { ObjectCheck.parseList(NativeEngine.checkPlate(angle, supports, everywhere)) }
                plateChecks = checks
            } catch (e: RuntimeException) {
                Log.w(TAG, "Checking the plate failed", e)
            }
        }
    }

    /** Applies one of the fixes offered with an issue. */
    fun fixIssue(issue: PrintIssue, fix: IssueFix) {
        val id = issue.objectId
        when (fix) {
            IssueFix.Supports -> {
                setOverride("support_material", "1")
                setOverride("support_material_auto", "1")
            }
            IssueFix.Brim -> setOverride("brim_width", "5")
            IssueFix.MakeOverhangsPrintable -> setOverride("make_overhang_printable", "1")
            IssueFix.Arrange -> arrange()
            IssueFix.ScaleToFit -> if (id != null) plateChange {
                NativeEngine.scaleToFit(id)
                refreshObjects()
            }
            IssueFix.Orient -> if (id != null) {
                stopPainting()
                plateChange("Finding the best orientation…") {
                    NativeEngine.optimizeOrientation(id)
                    refreshObjects()
                }
            }
            IssueFix.Repair -> if (id != null) {
                stopPainting()
                val painted = objects.firstOrNull { it.id == id }?.let { it.painted || it.supportPainted || it.seamPainted || it.fuzzyPainted } == true
                plateChange("Repairing the model…") {
                    val r = JSONObject(NativeEngine.repairObject(id))
                    refreshObjects()
                    withContext(Dispatchers.Main) {
                        val filled = r.optInt("holes_filled")
                        val left = r.optInt("open_edges")
                        message = (if (left == 0) "Repaired: filled $filled ${if (filled == 1) "hole" else "holes"}."
                                   else "Filled $filled holes; $left open edges are left, from holes too large to fill.") +
                            if (painted && r.optInt("repaired") > 0) " The painting on it was cleared." else ""
                    }
                }
            }
            IssueFix.PaintSupports -> if (id != null && mode == ViewMode.Plate) {
                select(id)
                showOverhangs = true
                overhangAngle = overhangThreshold.toFloat()
                startPainting(PaintMode.SUPPORTS)
            }
        }
    }

    // ------------------------------------------------------------------ mirror, split, cut

    /** Mirrors the selected object along a world axis: 0 X, 1 Y, 2 Z. */
    fun mirrorSelected(axis: Int) {
        val id = selectedId.takeIf { it >= 0 } ?: return
        plateChange {
            NativeEngine.mirrorObject(id, axis)
            refreshObjects()
        }
    }

    /**
     * Splits the selected object where its mesh is not connected: into separate objects, or into
     * parts of it, which get filament slots in turn on multi-material printers.
     */
    fun splitSelected(intoParts: Boolean) {
        val id = selectedId.takeIf { it >= 0 } ?: return
        stopPainting()
        plateChange("Splitting…") {
            val ids = JSONObject(NativeEngine.splitObject(id, intoParts)).getJSONArray("ids")
            refreshObjects()
            withContext(Dispatchers.Main) {
                if (ids.length() == 0) message = "The object is in one piece, so there is nothing to split."
                else if (!intoParts) message = "Split into ${ids.length()} objects."
            }
            if (ids.length() > 0) selectOnEngine(ids.getLong(0))
        }
    }

    /** The cut tool is open for the selected object. */
    var cutOpen by mutableStateOf(false); private set
    /** Height of the cut above the bed, in mm. */
    var cutHeight by mutableFloatStateOf(0f); private set
    var cutKeepUpper by mutableStateOf(true)
    var cutKeepLower by mutableStateOf(true)
    /** Turn the upper part over, onto its flat cut face, which prints without supports. */
    var cutUpperOnCut by mutableStateOf(true)

    fun openCut(open: Boolean) {
        val obj = selectedObject
        cutOpen = open && obj != null
        if (cutOpen && obj != null) {
            stopPainting()
            transformOpen = false
            objectSettingsOpen = false
            layFaceMode = false
            openText(false)
            moveCut((obj.size[2] / 2).toFloat())
        } else {
            NativeEngine.setCutPlane(selectedId, -1.0)
            redraw()
        }
    }

    fun moveCut(height: Float) {
        val obj = selectedObject ?: return
        cutHeight = height.coerceIn(0f, obj.size[2].toFloat())
        NativeEngine.setCutPlane(obj.id, cutHeight.toDouble())
        redraw()
    }

    fun cutSelected() {
        val id = selectedId.takeIf { it >= 0 } ?: return
        val height = cutHeight.toDouble()
        val upper = cutKeepUpper
        val lower = cutKeepLower
        val onCut = cutUpperOnCut
        cutOpen = false
        plateChange("Cutting…") {
            val ids = JSONObject(NativeEngine.cutObject(id, height, upper, lower, onCut)).getJSONArray("ids")
            NativeEngine.setCutPlane(-1, -1.0)
            refreshObjects()
            if (ids.length() > 0) selectOnEngine(ids.getLong(0))
        }
    }

    // ------------------------------------------------------------------ text

    /** The text tool is open for the selected object: a tap on the object puts the text there. */
    var textOpen by mutableStateOf(false); private set
    var plateText by mutableStateOf(PlateText()); private set
    /** The part that is changed along with [plateText], or 0 before the first tap. */
    var textPart by mutableLongStateOf(0L); private set
    private var textAt: TextPlace? = null
    private var textJob: Job? = null
    private val textLock = Mutex()
    /** Counts the texts, so that one still on its way does not become the next one. */
    private var textNumber = 0

    /** Where the text was tapped onto the object, and how the object stood then. */
    private inner class TextPlace(val origin: FloatArray, val dir: FloatArray) {
        private val stood = stand()
        private fun stand() = selectedObject?.let { listOf(it.id, it.offset.take(2), it.rotation, it.scale) }
        val holds get() = stand() == stood
    }

    fun openText(open: Boolean) {
        if (!open && !textOpen) return
        textOpen = open && selectedId >= 0
        leaveText()
        if (!textOpen) return
        stopPainting()
        transformOpen = false
        objectSettingsOpen = false
        layFaceMode = false
        if (cutOpen) openCut(false)
    }

    /** Lets go of the text on the object; the next tap adds another. */
    private fun leaveText() {
        textJob?.cancel()
        textPart = 0
        textAt = null
        textNumber++
    }

    /** Changes the text, and the one on the object with it, once typing or a slider rests. */
    fun changeText(text: PlateText) {
        plateText = text
        val at = textAt ?: return
        if (!at.holds) return leaveText()
        textJob?.cancel()
        textJob = viewModelScope.launch {
            delay(TEXT_DELAY_MS)
            putText(tapped = false)
        }
    }

    private fun putText(tapped: Boolean) {
        val id = selectedId
        val at = textAt ?: return
        val text = plateText
        if (text.text.isBlank()) {
            if (tapped) {
                message = "Type the text first, then tap where it goes."
                if (textPart == 0L) textAt = null
            }
            return
        }
        textJob?.cancel()
        val number = textNumber
        launchEngine { textLock.withLock {
            if (number != textNumber) return@withLock
            val previous = textPart
            val shape = TextShape.of(text)
            // All changes to one text are a single step to undo.
            if (previous == 0L) NativeEngine.pushUndo()
            val part = if (shape.sizes.isEmpty()) 0L else NativeEngine.putText(
                id, previous, shape.points, shape.sizes, (if (text.sunk) -text.depth else text.depth).toDouble(), text.angle.toDouble(),
                text.text.trim().replace('\n', ' '), at.origin, at.dir,
            )
            withContext(Dispatchers.Main) {
                if (part != 0L) { if (number == textNumber) textPart = part }
                else if (shape.sizes.isEmpty()) message = "The phone's font has no outlines for this text."
                else if (tapped) message = "Tap the selected object where the text goes."
            }
            refreshObjects()
        } }
    }

    fun removeText(text: ObjectText) {
        val id = selectedId
        plateChange {
            NativeEngine.removeText(id, text.id)
            refreshObjects()
        }
    }

    // ------------------------------------------------------------------ object settings

    /** The panel with the selected object's own settings is open. */
    var objectSettingsOpen by mutableStateOf(false); private set
    var objectSettings by mutableStateOf(ObjectSettings()); private set

    fun openObjectSettings(open: Boolean) {
        objectSettingsOpen = open && selectedId >= 0
        if (!objectSettingsOpen) return
        stopPainting()
        transformOpen = false
        layFaceMode = false
        openText(false)
        if (cutOpen) openCut(false)
        changeObject(remember = false) {}
    }

    /** Runs [block] on the selected object, then reads its settings and the plate back. */
    private fun changeObject(remember: Boolean = true, block: (Long) -> Unit) {
        val id = selectedId.takeIf { it >= 0 } ?: return
        launchEngine {
            if (remember) NativeEngine.pushUndo()
            block(id)
            val settings = ObjectSettings.parse(NativeEngine.objectSettingsJson(id))
            withContext(Dispatchers.Main) { if (id == selectedId) objectSettings = settings }
            refreshObjects()
        }
    }

    /** Variable layer height at PrusaSlicer's quality/speed factor; below 0 turns it off. */
    fun setLayerQuality(quality: Float) = changeObject { NativeEngine.setLayerQuality(it, quality) }

    /** Sets an option of the selected object, or of its height range from [rangeMin] (>= 0); "" removes it. */
    fun setObjectOption(rangeMin: Double, key: String, value: String) = changeObject { NativeEngine.setObjectOption(it, rangeMin, key, value) }

    /** Adds ([oldMin] < 0), moves or (min >= max) removes a height range of the selected object. */
    fun editHeightRange(oldMin: Double, min: Double, max: Double) = changeObject { NativeEngine.editHeightRange(it, oldMin, min, max) }

    // ------------------------------------------------------------------ painting

    // Paint calls run one at a time in the order they were made, so ending one session and
    // starting the next cannot overtake each other.
    private val paintThread = Dispatchers.Default.limitedParallelism(1)

    /** [PaintMode.SUPPORTS] or [PaintMode.COLORS] while the selected object is painted, else null. */
    var paintMode by mutableStateOf<Int?>(null); private set
    var paintTool by mutableIntStateOf(PaintMode.TOOL_BRUSH)
    /** What the brush puts down: a support state, or a 1-based extruder; 0 erases. */
    var paintState by mutableIntStateOf(PaintMode.ENFORCE)
    /** Brush radius in mm. */
    var brushRadius by mutableFloatStateOf(3f)
    /** A sphere brush also paints faces turned away from the camera, such as both sides of a thin wall. */
    var brushSphere by mutableStateOf(false)
    /** Smart fill stops at edges sharper than this, in degrees. */
    var fillAngle by mutableFloatStateOf(30f)
    /** Height of the band the height tool paints, in mm. */
    var heightRange by mutableFloatStateOf(1f)
    /** Supports: paint only overhangs tilted less than [overhangAngle] from the bed. */
    var overhangsOnly by mutableStateOf(false)
    var showOverhangs by mutableStateOf(false)
    var overhangAngle by mutableFloatStateOf(45f)
    var paintCanUndo by mutableStateOf(false); private set

    /** Brush for the 3D view while painting. */
    val paintBrush: PaintBrush?
        get() = paintMode?.let { mode ->
            PaintBrush(
                state = paintState, radius = brushRadius, tool = paintTool, sphere = brushSphere,
                fillAngle = fillAngle, heightRange = heightRange,
                overhangAngle = if (mode == PaintMode.SUPPORTS && overhangsOnly) overhangAngle else 0f,
            )
        }

    /** Shows the overhangs at [overhangAngle] over the object while painting supports. */
    fun updateOverhangHighlight() {
        val angle = if (paintMode == PaintMode.SUPPORTS && (showOverhangs || overhangsOnly)) overhangAngle else 0f
        launchEngine(dispatcher = paintThread) { NativeEngine.paintHighlightOverhangs(angle) }
    }

    /** Paints the selected support state on every overhang at [overhangAngle]. */
    fun paintAllOverhangs() {
        val state = paintState
        val angle = overhangAngle
        launchEngine(dispatcher = paintThread) {
            val painted = NativeEngine.paintOverhangs(state, angle)
            withContext(Dispatchers.Main) {
                if (painted) supportsFollowPainting() else message = "No overhangs flatter than ${angle.toInt()}° on this object."
            }
            refreshPaint()
        }
    }

    fun startPainting(mode: Int) {
        val obj = selectedObject ?: return
        layFaceMode = false
        transformOpen = false
        // Filament painting starts with a slot the object does not print with yet.
        paintState = if (mode == PaintMode.COLORS) (1..extruderCount).firstOrNull { it !in obj.extruders } ?: 1 else PaintMode.ENFORCE
        launchEngine("Preparing the brush…", paintThread) {
            val ok = NativeEngine.paintBegin(obj.id, mode)
            withContext(Dispatchers.Main) {
                paintMode = if (ok) mode else null
                paintCanUndo = false
                if (ok && mode == PaintMode.SUPPORTS && (showOverhangs || overhangsOnly)) updateOverhangHighlight()
                redraw()
            }
        }
    }

    fun stopPainting() {
        if (paintMode == null) return
        paintMode = null
        launchEngine(dispatcher = paintThread) {
            NativeEngine.paintEnd()
            refreshObjects()
        }
    }

    /** A stroke was stored in the model. */
    fun onPainted() {
        supportsFollowPainting()
        launchEngine(dispatcher = paintThread) { refreshPaint() }
    }

    /** Painted enforcers only print with supports on; turn on the ones that follow the painting. */
    private fun supportsFollowPainting() {
        if (paintMode == PaintMode.SUPPORTS && paintState == PaintMode.ENFORCE && value("support_material") != "1") {
            setOverride("support_material", "1")
            setOverride("support_material_auto", "0")
            message = "Supports now print where you paint them. The Supports chip changes this."
        }
    }

    fun undoPaint() = launchEngine(dispatcher = paintThread) {
        NativeEngine.paintUndo()
        refreshPaint()
    }

    fun clearPaint() = launchEngine(dispatcher = paintThread) {
        NativeEngine.paintClear()
        refreshPaint()
    }

    private suspend fun refreshPaint() {
        val state = PaintState.parse(NativeEngine.paintStateJson())
        withContext(Dispatchers.Main) { paintCanUndo = state.canUndo }
        refreshObjects()
    }

    fun deleteSelected() {
        val id = selectedId.takeIf { it >= 0 } ?: return
        plateChange {
            NativeEngine.removeObject(id)
            refreshObjects()
        }
    }

    fun duplicateSelected() {
        val id = selectedId.takeIf { it >= 0 } ?: return
        plateChange {
            val newId = NativeEngine.duplicateObject(id)
            refreshObjects()
            if (newId > 0) selectOnEngine(newId)
        }
    }

    fun centerSelected() {
        val id = selectedId.takeIf { it >= 0 } ?: return
        plateChange {
            NativeEngine.centerObject(id)
            refreshObjects()
        }
    }

    fun arrange() = plateChange("Arranging…") {
        NativeEngine.arrange()
        refreshObjects()
    }

    fun clearPlate() = plateChange {
        NativeEngine.clearPlate()
        NativeEngine.clearPreview()
        withContext(Dispatchers.Main) {
            result = null
            mode = ViewMode.Plate
        }
        refreshObjects()
    }

    // ------------------------------------------------------------------ calibration

    private fun layerHeights(): Pair<Double, Double> {
        val layer = value("layer_height")?.toDoubleOrNull() ?: 0.2
        return Calibration.firstLayerHeight(value("first_layer_height"), layer) to layer
    }

    /** How the printer's firmware sets pressure advance, or null when it has none. */
    val pressureAdvanceCommand: String?
        get() = Calibration.pressureAdvanceCommand(value("start_gcode").orEmpty(), value("gcode_flavor").orEmpty())

    /** Places a calibration object on the plate in place of what is there, which undo brings back. */
    private fun placeCalibration(
        shape: String, sections: Int, sectionHeight: Double, commands: List<Pair<Double, String>>, options: Map<String, String> = emptyMap(),
    ) {
        stopPainting()
        plateRequests++
        plateChange("Preparing the test print…") {
            val ids = JSONObject(
                NativeEngine.addCalibration(
                    shape, sections, sectionHeight, commands.map { it.first }.toDoubleArray(), commands.map { it.second }.toTypedArray(),
                ),
            ).getJSONArray("ids")
            val id = ids.getLong(0)
            // Test prints that are judged by their walls print with walls only.
            for ((key, value) in options) NativeEngine.setObjectOption(id, -1.0, key, value)
            NativeEngine.clearPreview()
            withContext(Dispatchers.Main) {
                result = null
                mode = ViewMode.Plate
            }
            refreshObjects()
            selectOnEngine(id)
        }
    }

    fun placeTemperatureTower(start: Int, step: Int, sections: Int) {
        val (first, layer) = layerHeights()
        val commands = Calibration.temperatureCommands(Calibration.temperatures(start, step, sections), first, layer)
        placeCalibration("temperature_tower", sections, Calibration.SECTION_HEIGHT, commands)
    }

    fun placePressureAdvanceTower(start: Double, perMm: Double, height: Int) {
        val template = pressureAdvanceCommand ?: return
        val commands = Calibration.pressureAdvanceCommands(template, start, perMm, height, layerHeights().first)
        placeCalibration(
            "square_tower", height, 1.0, commands,
            mapOf("perimeters" to "2", "fill_density" to "0%", "top_solid_layers" to "0", "bottom_solid_layers" to "1"),
        )
    }

    /** Width of the flow cube's walls: 1.125 times the nozzle, a common default. */
    val flowWallWidth: Double get() = (value("nozzle_diameter")?.split(',')?.firstOrNull()?.toDoubleOrNull() ?: 0.4) * 1.125

    fun placeFlowCube() {
        val width = Calibration.format(flowWallWidth, 3)
        placeCalibration(
            "hollow_cube", 1, Calibration.CUBE_HEIGHT, emptyList(),
            mapOf(
                "perimeters" to "2", "fill_density" to "0%", "top_solid_layers" to "0", "bottom_solid_layers" to "1",
                "perimeter_extrusion_width" to width, "external_perimeter_extrusion_width" to width,
            ),
        )
    }

    /** Uses a calibrated value for every filament slot, until it is saved in a filament profile. */
    fun useTemperature(celsius: Int) {
        setOverride("temperature", Calibration.allSlots(celsius.toString(), extruderCount))
        message = "Printing at $celsius °C. Save it in a filament profile to keep it."
    }

    fun useFlow(multiplier: Double) {
        setOverride("extrusion_multiplier", Calibration.allSlots(Calibration.format(multiplier, 3), extruderCount))
        message = "Extrusion multiplier set to ${Calibration.format(multiplier, 3)}. Save it in a filament profile to keep it."
    }

    fun usePressureAdvance(advance: Double) {
        val template = pressureAdvanceCommand ?: return
        val command = template.replace("{value}", Calibration.format(advance, 4))
        // In the filament's start G-code, which runs after the printer's.
        val current = ModelFiles.parseStrings(value("start_filament_gcode").orEmpty())
        val updated = List(extruderCount) { i -> Calibration.withPressureAdvance(current.getOrElse(i) { current.lastOrNull().orEmpty() }, command) }
        setOverride("start_filament_gcode", ModelFiles.serializeStrings(updated))
        message = "Pressure advance set to ${Calibration.format(advance, 4)}. Save it in a filament profile to keep it."
    }

    // ------------------------------------------------------------------ undo

    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    fun undo() = launchEngine { if (NativeEngine.undo()) afterHistory() }

    fun redo() = launchEngine { if (NativeEngine.redo()) afterHistory() }

    private suspend fun afterHistory() {
        withContext(Dispatchers.Main) {
            transformOpen = false
            if (cutOpen) openCut(false)
        }
        refreshObjects()
        if (objectSettingsOpen) changeObject(remember = false) {}
    }

    /** Runs a change of the plate, which undo can take back. */
    private fun plateChange(busy: String? = null, block: suspend () -> Unit) = launchEngine(busy) {
        NativeEngine.pushUndo()
        block()
    }

    // ------------------------------------------------------------------ stops at a layer

    /** Pauses and filament changes of the plate; the next slice prints them. */
    var layerStops by mutableStateOf(LayerStops()); private set

    /** Objects printed one after the other have no layers in common to stop at. */
    val canStopAtLayers: Boolean
        get() = value("complete_objects") != "1"

    /** Adds a stop before the layer at [z], in place of one that is there. */
    fun addLayerStop(z: Double, type: StopType, slot: Int = 1) {
        val color = when (type) {
            StopType.SLOT -> slotColors.getOrElse(slot - 1) { "#808080" }
            StopType.FILAMENT -> STOP_COLORS[layerStops.stops.count { it.type == StopType.FILAMENT } % STOP_COLORS.size]
            StopType.PAUSE -> "#808080"
        }
        setLayerStops(layerStops.with(LayerStop(z, type, slot, color)))
    }

    fun removeLayerStop(stop: LayerStop) = setLayerStops(layerStops.without(stop.z))

    private fun setLayerStops(stops: List<LayerStop>) = plateChange {
        NativeEngine.setLayerStops(
            stops.map { it.z }.toDoubleArray(), stops.map { it.type.id }.toTypedArray(),
            stops.map { it.slot }.toIntArray(), stops.map { it.color }.toTypedArray(),
        )
        refreshObjects()
    }

    // ------------------------------------------------------------------ slicing

    /** Slices the plate; with [openPreview] the preview opens when it is done. */
    fun slice(context: Context, openPreview: Boolean = true) {
        if (slicing) return
        stopPainting()
        slicing = true
        sliceProgress = 0
        sliceStatus = "Preparing"
        layFaceMode = false
        val outDir = File(context.cacheDir, "gcode").apply {
            deleteRecursively()
            mkdirs()
        }
        val settings = plateSettings()
        val keys = settings.keys.toTypedArray()
        val values = keys.map { settings.getValue(it) }.toTypedArray()
        val filamentNames = filaments.toTypedArray()
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) {
                SliceResult.parse(
                    NativeEngine.slice(printer, print, filamentNames, keys, values, outDir.absolutePath + "/") { percent, text ->
                        viewModelScope.launch(Dispatchers.Main) {
                            sliceProgress = percent
                            sliceStatus = text
                        }
                    }
                )
            }
            slicing = false
            if (r.ok) {
                result = r
                resultStale = false
                spoolsCounted = false
                if (openPreview) mode = ViewMode.Preview
                layerRange = 0..(r.layerZs.size - 1).coerceAtLeast(0)
                moveFraction = 1f
                // Multi-color prints open in the filament view, single-color ones keep the chosen view.
                if (r.extrudersUsed.size > 1 && viewType == 0) viewType = VIEW_TYPE_TOOL
                syncSlots()
                if (r.warnings.isNotEmpty()) {
                    val fixable = Printability.sliceIssues(r.warnings, automaticSupports, hasBrim, overhangsPrintable).any { it.fixes.isNotEmpty() }
                    message = r.warnings.joinToString("\n") + if (fixable) "\n\nFixes are under Check print." else ""
                } else if (mode != ViewMode.Preview) {
                    message = "Sliced. Open the preview to print or save the G-code."
                }
            } else if (!r.canceled) {
                message = r.error ?: "Slicing failed."
            }
            redraw()
        }
    }

    fun cancelSlice() = NativeEngine.cancelSlice()

    fun showPlate() {
        mode = ViewMode.Plate
        redraw()
    }

    /**
     * Shows the preview. As in desktop slicers, the plate is sliced first when there is no
     * preview yet or the plate or settings changed since.
     */
    fun openPreview(context: Context) {
        when {
            slicing -> Unit
            result != null && !resultStale -> showPreview()
            objects.isNotEmpty() -> slice(context, openPreview = true)
            result != null -> showPreview()
            else -> message = "Add a model to the plate first."
        }
    }

    fun showPreview() {
        if (result != null) {
            mode = ViewMode.Preview
            redraw()
        }
    }

    fun changeLayerRange(range: IntRange) {
        // The moves slider works on the top layer; start a new top layer at its end, as PrusaSlicer does.
        if (range.last != layerRange.last) moveFraction = 1f
        layerRange = range
        redraw()
    }

    fun changeMoveFraction(f: Float) {
        moveFraction = f
        redraw()
    }

    fun changeViewType(type: Int) {
        viewType = type
        redraw()
    }

    fun changeShowTravel(show: Boolean) {
        showTravel = show
        redraw()
    }

    fun onPreviewInfo(info: PreviewInfo) {
        previewInfo = info
    }

    // ------------------------------------------------------------------ helpers

    private fun launchEngine(busy: String? = null, dispatcher: CoroutineDispatcher = Dispatchers.Default, block: suspend () -> Unit) {
        viewModelScope.launch {
            if (busy != null) busyMessage = busy
            try {
                engineReady.await()
                withContext(dispatcher) { block() }
            } catch (t: Throwable) {
                message = t.message ?: t.toString()
            } finally {
                if (busy != null) busyMessage = null
            }
        }
    }

    companion object {
        const val BUNDLE_ASSET = "profiles/AnycubicKobra3.ini"
        /** Always loaded: AndSlice's Kobra 3 profiles, the custom printer base and PrusaSlicer's generic filaments. */
        val BASE_BUNDLES = listOf(BUNDLE_ASSET, "profiles/CustomPrinter.ini", "profiles/vendors/Templates.ini")
        const val CUSTOM_PRINTER_BASE = "Custom printer"
        const val CUSTOM_PRINT = "0.20mm Standard @Custom"
        const val CUSTOM_FILAMENT = "Generic PLA @Template"
        private const val TAG = "AndSlice"
        /** Filaments loaded by hand have no color of their own; these tell them apart in the preview. */
        private val STOP_COLORS = listOf("#1E88E5", "#F4511E", "#43A047", "#8E24AA", "#FDD835")
        private const val TEXT_DELAY_MS = 300L
        private const val AUTOSAVE_DELAY_MS = 2_000L
        /** Keys behind the quick settings bar, kept when the print profile changes. */
        /** Filament slot of the supports and of their interface layers, 1-based; 0 is the slot loaded at the layer. */
        val SUPPORT_SLOT_KEYS = listOf("support_material_extruder", "support_material_interface_extruder")

        val QUICK_SETTINGS = setOf(
            "support_material", "support_material_auto", "support_material_buildplate_only", "support_material_style",
            "fill_density", "brim_width",
            "make_overhang_printable", "make_overhang_printable_angle", "make_overhang_printable_hole_size",
        ) + SUPPORT_SLOT_KEYS + SupportInterface.KEYS
        private const val KEY_PRINTER = "printer"
        private const val KEY_PRINT = "print"
        private const val KEY_FILAMENT = "filament"
        private const val KEY_FILAMENTS = "filaments"
        private const val KEY_COLORS = "slot_colors"
        /** Starting colors of the ACE slots until the user picks the loaded ones. */
        val DEFAULT_SLOT_COLORS = listOf("#F2F2F2", "#2B2B2B", "#D32F2F", "#1E88E5")
        private const val KEY_OVERRIDES = "overrides"
    }
}

private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
