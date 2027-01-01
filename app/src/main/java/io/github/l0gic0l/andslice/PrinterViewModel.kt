package io.github.l0gic0l.andslice

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.l0gic0l.andslice.octoprint.DiscoveredServer
import io.github.l0gic0l.andslice.octoprint.FilamentSlot
import io.github.l0gic0l.andslice.octoprint.Heater
import io.github.l0gic0l.andslice.octoprint.OctoPrintClient
import io.github.l0gic0l.andslice.octoprint.OctoPrintException
import io.github.l0gic0l.andslice.octoprint.OctoPrintVersion
import io.github.l0gic0l.andslice.octoprint.PlateObject
import io.github.l0gic0l.andslice.octoprint.PrintRecord
import io.github.l0gic0l.andslice.octoprint.PrintTuning
import io.github.l0gic0l.andslice.octoprint.PrinterFile
import io.github.l0gic0l.andslice.octoprint.PrinterHost
import io.github.l0gic0l.andslice.octoprint.PrinterMacro
import io.github.l0gic0l.andslice.octoprint.PrinterStatus
import io.github.l0gic0l.andslice.octoprint.TemperatureSample
import io.github.l0gic0l.andslice.octoprint.Webcam
import io.github.l0gic0l.andslice.octoprint.discoverOctoPrint
import io.github.l0gic0l.andslice.monitor.PrintMonitorService
import io.github.l0gic0l.andslice.printers.PrinterStore
import io.github.l0gic0l.andslice.printers.SavedPrinter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs

/**
 * The saved printers, and the active one's connection (OctoPrint, Moonraker or PrusaLink):
 * live status, camera, uploads, job and machine control.
 */
class PrinterViewModel(app: Application) : AndroidViewModel(app) {

    var printers by mutableStateOf<List<SavedPrinter>>(emptyList()); private set
    var activeId by mutableStateOf(""); private set
    val active: SavedPrinter? get() = printers.firstOrNull { it.id == activeId }

    val url: String get() = active?.url.orEmpty()
    val apiKey: String get() = active?.apiKey.orEmpty()
    /** Moonraker (and so Rinkhals) usually needs no API key, so the address alone is enough. */
    val configured: Boolean get() = url.isNotBlank()

    var version by mutableStateOf<OctoPrintVersion?>(null); private set
    var status by mutableStateOf<PrinterStatus?>(null); private set
    /** False for a printer that takes prints, but no temperatures, moves or G-code. */
    var remoteControl by mutableStateOf(true); private set
    var webcam by mutableStateOf<Webcam?>(null); private set
    /** Why the last status request failed, or null when it worked. */
    var connectionError by mutableStateOf<String?>(null); private set

    var testing by mutableStateOf(false); private set
    var testResult by mutableStateOf<String?>(null); private set

    /** Upload progress 0..1 while a file is being sent, else null. */
    var uploadProgress by mutableStateOf<Float?>(null); private set

    var discovering by mutableStateOf(false); private set
    var discovered by mutableStateOf<List<DiscoveredServer>>(emptyList()); private set

    var message by mutableStateOf<String?>(null)

    /** Counts requests to show the printer screen, e.g. from the print notification. */
    var showRequests by mutableIntStateOf(0); private set

    fun requestShow() {
        showRequests++
    }

    /** Set when a print could be followed in a notification, but Android does not allow them yet. */
    var wantsNotificationPermission by mutableStateOf(false)

    init {
        val state = PrinterStore.load(app)
        printers = state.printers
        activeId = state.activeId
    }

    /** The detected server; found again after a failure, in case the printer was off. */
    private var host: PrinterHost? = null

    private suspend fun client(): PrinterHost = host ?: PrinterHost.connect(url, apiKey).also { host = it }

    // ------------------------------------------------------------------ saved printers

    private fun store() = PrinterStore.save(getApplication(), PrinterStore.State(printers, activeId))

    /** Drops everything learned about the previous connection. */
    private fun resetConnection() {
        host = null
        version = null
        remoteControl = true
        status = null
        webcam = null
        connectionError = null
        testResult = null
        temperatures = emptyList()
        macros = emptyList()
        plateObjects = emptyList()
        endTuning()
        files = null
        history = emptyList()
        filesError = null
        webUrl = null
        webError = null
    }

    fun setActive(id: String) {
        if (id == activeId || printers.none { it.id == id }) return
        activeId = id
        store()
        resetConnection()
    }

    fun addPrinter(printer: SavedPrinter) {
        printers = printers + printer
        activeId = printer.id
        store()
        resetConnection()
    }

    /** Replaces the saved printer with the same id. */
    fun updatePrinter(printer: SavedPrinter) {
        val old = printers.firstOrNull { it.id == printer.id } ?: return
        printers = printers.map { if (it.id == printer.id) printer else it }
        store()
        if (printer.id == activeId && (old.url != printer.url || old.apiKey != printer.apiKey || old.webcamUrl != printer.webcamUrl ||
                old.webUrl != printer.webUrl)) {
            resetConnection()
        }
    }

    /** Removes a saved printer; the last one cannot be removed. */
    fun removePrinter(id: String) {
        if (printers.size <= 1) return
        printers = printers.filter { it.id != id }
        if (activeId == id) {
            activeId = printers.first().id
            resetConnection()
        }
        store()
    }

    /** Changes the profile of the active printer, e.g. to another nozzle variant. */
    fun setActivePreset(preset: String) {
        active?.let { if (it.preset != preset) updatePrinter(it.copy(preset = preset)) }
    }

    fun saveConnection(
        newUrl: String,
        newKey: String,
        newWebcam: String = active?.webcamUrl.orEmpty(),
        newWeb: String = active?.webUrl.orEmpty(),
    ) {
        val printer = active ?: return
        updatePrinter(
            printer.copy(
                url = if (newUrl.isBlank()) "" else OctoPrintClient.normalizeUrl(newUrl),
                apiKey = newKey.trim(),
                webcamUrl = newWebcam.trim(),
                webUrl = if (newWeb.isBlank()) "" else OctoPrintClient.normalizeUrl(newWeb),
            )
        )
        resetConnection()
    }

    fun forgetConnection() = saveConnection("", "", "", "")

    // ------------------------------------------------------------------ web interface

    /** The printer's web interface, once found. */
    var webUrl by mutableStateOf<String?>(null); private set
    var webError by mutableStateOf<String?>(null); private set

    /** The address set for the printer, or the one the server's kind suggests. */
    fun findWebInterface() {
        if (webUrl != null) return
        active?.webUrl?.takeIf { it.isNotBlank() }?.let {
            webUrl = it
            return
        }
        if (!configured) {
            webError = "Connect the printer first."
            return
        }
        viewModelScope.launch {
            try {
                webUrl = client().webInterface()
                webError = null
            } catch (e: OctoPrintException) {
                webError = e.message
            }
        }
    }

    // ------------------------------------------------------------------ status

    /** Checks the given address and key without saving them. */
    fun testConnection(testUrl: String, testKey: String) {
        if (testing) return
        testing = true
        testResult = null
        viewModelScope.launch {
            testResult = try {
                val v = PrinterHost.connect(testUrl, testKey.trim()).version()
                "Connected to ${v.text}"
            } catch (e: OctoPrintException) {
                e.message
            } finally {
                testing = false
            }
        }
    }

    /** Refreshes the printer status every two seconds until the caller is cancelled. */
    suspend fun pollStatus() {
        while (configured) {
            refreshStatus()
            delay(2_000)
        }
    }

    suspend fun refreshStatus() {
        if (!configured) return
        try {
            val c = client()
            if (version == null) {
                version = c.version()
                remoteControl = c.remoteControl
                macros = optional { c.macros() }
                temperatures = optional { c.temperatureHistory() }
            }
            if (webcam == null) webcam = findWebcam(c)
            val s = c.status()
            status = s
            connectionError = null
            record(s)
            if (s.printing || s.paused) {
                refreshTuning(c)
                plateObjects = optional { c.plateObjects() }
            } else {
                endTuning()
                plateObjects = emptyList()
            }
            // A print started elsewhere, such as on the printer's screen, gets a notification too.
            if (s.printing || s.paused) followPrint(s)
        } catch (e: OctoPrintException) {
            connectionError = e.message
            status = null
            host = null
        }
    }

    /** The address set for the printer, or what the server reports. */
    private suspend fun findWebcam(c: PrinterHost): Webcam? {
        val manual = active?.webcamUrl.orEmpty()
        if (manual.isNotEmpty()) {
            val isSnapshot = "snapshot" in manual || manual.endsWith(".jpg", true)
            return Webcam(streamUrl = manual.takeUnless { isSnapshot }, snapshotUrl = manual.takeIf { isSnapshot })
        }
        return try {
            c.webcam()
        } catch (e: OctoPrintException) {
            null
        }
    }

    // ------------------------------------------------------------------ jobs

    /** Follows the print of the active printer in a notification, unless that is already happening. */
    private fun followPrint(status: PrinterStatus? = null) {
        val printer = active ?: return
        if (PrintMonitorService.following.value == printer.id) return
        val context = getApplication<Application>()
        val prefs = context.getSharedPreferences(PreferencesViewModel.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PreferencesViewModel.KEY_PRINT_NOTIFICATIONS, true)) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            wantsNotificationPermission = true
            return
        }
        PrintMonitorService.start(context, printer, status)
    }

    /** Android allowed notifications: follow the print that is running. */
    fun onNotificationsAllowed() {
        if (status?.let { it.printing || it.paused } == true) followPrint(status)
    }

    /** Whether one of the [twins] can start a print now, and what it is doing. */
    data class TwinState(val free: Boolean, val text: String)

    /** The other printers that can print what was sliced for the active one: connected, and with the same profile. */
    val twins: List<SavedPrinter> get() = printers.filter { it.id != activeId && it.url.isNotBlank() && it.preset == active?.preset }

    /** By printer id; a printer is missing while it has not answered yet. */
    var twinStates by mutableStateOf<Map<String, TwinState>>(emptyMap()); private set

    private var twinCheck: Job? = null

    fun checkTwins() {
        twinStates = emptyMap()
        twinCheck?.cancel()
        twinCheck = viewModelScope.launch {
            for (twin in twins) launch {
                val state = try {
                    val s = PrinterHost.connect(twin.url, twin.apiKey).status()
                    TwinState(s.ready && !s.printing && !s.paused, if (s.ready && !s.printing && !s.paused) "Ready" else s.state.ifEmpty { "Not ready" })
                } catch (e: OctoPrintException) {
                    TwinState(false, "Not reachable")
                }
                twinStates = twinStates + (twin.id to state)
            }
        }
    }

    /**
     * Sends [file] to the printers in [to], one after the other, and with [print] starts it on each. A printer that
     * fails does not keep the others from it. [onSent] is called for each that took it.
     */
    fun upload(file: File, print: Boolean, to: Set<String> = setOf(activeId), onSent: () -> Unit = {}) {
        val targets = printers.filter { it.id in to && it.url.isNotBlank() }
        if (targets.isEmpty() || uploadProgress != null) return
        uploadProgress = 0f
        val own = activeId
        // Started now, while the app is in front; it waits for the print to begin.
        if (print && targets.any { it.id == own }) followPrint()
        viewModelScope.launch {
            val sent = mutableListOf<String>()
            val failed = mutableListOf<String>()
            try {
                targets.forEachIndexed { i, target ->
                    try {
                        val host = if (target.id == activeId) client() else PrinterHost.connect(target.url, target.apiKey)
                        host.upload(file, print) { p -> uploadProgress = (i + p) / targets.size }
                        sent += target.name
                        onSent()
                    } catch (e: OctoPrintException) {
                        failed += if (targets.size == 1) e.message.orEmpty() else "${target.name}: ${e.message}"
                        if (print && target.id == own) PrintMonitorService.stop(getApplication())
                    }
                }
                val names = sent.dropLast(1).joinToString().let { if (it.isEmpty()) "" else "$it and " } + sent.lastOrNull().orEmpty()
                val done = when {
                    sent.isEmpty() -> null
                    !print -> "Uploaded ${file.name} to $names."
                    else -> "Sent ${file.name} to $names and started the print${if (sent.size > 1) "s" else ""}."
                }
                message = (listOfNotNull(done) + failed).joinToString(" ")
                if (activeId == own && targets.any { it.id == own } && sent.isNotEmpty()) {
                    refreshStatus()
                    if (files != null) loadFiles()
                }
            } finally {
                uploadProgress = null
            }
        }
    }

    fun pauseOrResume() = command { client().pauseOrResume() }

    fun cancelPrint() = command { client().cancel() }

    // ------------------------------------------------------------------ filament slots

    /** What the printer's ACE holds; null when the printer does not report it. Throws when unreachable. */
    suspend fun readFilamentSlots(): List<FilamentSlot>? {
        if (!configured) throw OctoPrintException("Connect the printer first, on the printer screen.")
        return client().filamentSlots()
    }

    // ------------------------------------------------------------------ files on the printer

    /** G-code on the printer, newest first; null until loaded. */
    var files by mutableStateOf<List<PrinterFile>?>(null); private set
    /** Recent prints, newest first (Moonraker only). */
    var history by mutableStateOf<List<PrintRecord>>(emptyList()); private set
    var filesError by mutableStateOf<String?>(null); private set
    var loadingFiles by mutableStateOf(false); private set
    private val detailsLoading = mutableSetOf<String>()

    fun loadFiles() {
        if (!configured || loadingFiles) return
        loadingFiles = true
        viewModelScope.launch {
            try {
                val c = client()
                val known = files.orEmpty().associateBy { it.path }
                // Details already looked up stay, unless the file changed.
                files = c.files().map { f -> known[f.path]?.takeIf { it.modified == f.modified && it.detailed } ?: f }
                history = c.history()
                filesError = null
            } catch (e: OctoPrintException) {
                filesError = e.message
            } finally {
                loadingFiles = false
            }
        }
    }

    /** Looks up a file's estimate and thumbnail once, when it is shown. */
    fun loadDetails(file: PrinterFile) {
        if (file.detailed || !detailsLoading.add(file.path)) return
        viewModelScope.launch {
            try {
                val detailed = client().fileDetails(file)
                files = files?.map { if (it.path == file.path) detailed else it }
            } catch (e: OctoPrintException) {
                // The list works without details.
            } finally {
                detailsLoading.remove(file.path)
            }
        }
    }

    fun printFile(path: String, name: String = path.substringAfterLast('/')) = command("Starting $name…") {
        followPrint()
        try {
            client().printFile(path)
        } catch (e: OctoPrintException) {
            PrintMonitorService.stop(getApplication())
            throw e
        }
    }

    fun deleteFile(file: PrinterFile) = command {
        client().deleteFile(file.path)
        files = files?.filter { it.path != file.path }
        message = "Deleted ${file.name}."
    }

    // ------------------------------------------------------------------ temperatures and macros

    /** Readings of the last minutes, oldest first. */
    var temperatures by mutableStateOf<List<TemperatureSample>>(emptyList()); private set
    var macros by mutableStateOf<List<PrinterMacro>>(emptyList()); private set

    private fun record(s: PrinterStatus) {
        if (s.hotend == null && s.bed == null) return
        val now = System.currentTimeMillis()
        temperatures = temperatures.filter { it.timeMs in now - TEMPERATURE_SPAN_MS..now } + TemperatureSample(now, s.hotend, s.bed)
    }

    /** What the app can do without: a server that does not offer it is no failure. */
    private suspend fun <T> optional(block: suspend () -> List<T>): List<T> = try {
        block()
    } catch (e: OctoPrintException) {
        emptyList()
    }

    fun runMacro(macro: PrinterMacro) = command("${macro.label}…") { client().sendGcode(macro.script) }

    // ------------------------------------------------------------------ tuning a running print

    enum class Tune { Speed, Flow, Fan, Height }

    /**
     * How the running print is tuned; null when nothing prints. What the server does not report starts from
     * the sliced values and follows the changes made here.
     */
    var tuning by mutableStateOf<PrintTuning?>(null); private set
    /** False when the values are only what was set here. */
    var tuningReported by mutableStateOf(false); private set

    private val tuningJobs = mutableMapOf<Tune, Job>()
    private var heightToSend = 0.0

    private fun endTuning() {
        tuningJobs.values.forEach { it.cancel() }
        tuningJobs.clear()
        heightToSend = 0.0
        tuning = null
    }

    private suspend fun refreshTuning(c: PrinterHost) {
        // A change that is still on its way would jump back.
        if (tuningJobs.isNotEmpty()) return
        val now = c.tuning()
        if (tuningJobs.isNotEmpty() || host !== c) return
        tuningReported = now != null && now != PrintTuning()
        tuning = if (now == null || tuningReported) now else tuning ?: PrintTuning(100, 100, null, 0.0)
    }

    fun setTuning(kind: Tune, percent: Int) {
        val t = tuning ?: return
        tuning = when (kind) {
            Tune.Speed -> t.copy(speedPercent = percent)
            Tune.Flow -> t.copy(flowPercent = percent)
            else -> t.copy(fanPercent = percent)
        }
        sendTuning(kind) {
            when (kind) {
                Tune.Speed -> it.setSpeed(percent)
                Tune.Flow -> it.setFlow(percent)
                else -> it.setFan(percent)
            }
        }
    }

    /** Moves the nozzle up, or with a negative [mm] down, for the rest of the print. */
    fun adjustHeight(mm: Double) {
        val t = tuning ?: return
        tuning = t.copy(zOffset = (t.zOffset ?: 0.0) + mm)
        heightToSend += mm
        sendTuning(Tune.Height) {
            val move = heightToSend
            heightToSend = 0.0
            // Taps up and down that cancel out leave rounding only.
            if (abs(move) > 0.0005) it.moveZOffset(move)
        }
    }

    /** Several taps in a row become one command. */
    private fun sendTuning(kind: Tune, send: suspend (PrinterHost) -> Unit) {
        tuningJobs.remove(kind)?.cancel()
        lateinit var job: Job
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(TUNING_DELAY_MS)
            try {
                // A tap in the meantime must not lose a command that is half sent.
                withContext(NonCancellable) { send(client()) }
            } catch (e: OctoPrintException) {
                message = e.message
            } finally {
                if (tuningJobs[kind] === job) tuningJobs.remove(kind)
            }
        }
        tuningJobs[kind] = job
        job.start()
    }

    // ------------------------------------------------------------------ objects of a running print

    /** What is on the plate of the running print; empty when the printer does not tell the objects apart. */
    var plateObjects by mutableStateOf<List<PlateObject>>(emptyList()); private set

    fun skipObject(o: PlateObject) = command("Skipping ${o.label}…") { client().skipObject(o.name) }

    // ------------------------------------------------------------------ machine control

    fun setTemperature(heater: Heater, celsius: Int) = command { client().setTemperature(heater, celsius) }

    /** Heats hotend and bed together, as a preheat button does; 0 turns both off. */
    fun preheat(hotend: Int, bed: Int) = command {
        client().setTemperature(Heater.Hotend, hotend)
        client().setTemperature(Heater.Bed, bed)
    }

    fun home() = command("Homing…") { client().home() }

    fun jog(x: Double = 0.0, y: Double = 0.0, z: Double = 0.0) = command { client().jog(x, y, z) }

    fun sendGcode(script: String) {
        if (script.isBlank()) return
        command("Sent.") { client().sendGcode(script.trim()) }
    }

    fun emergencyStop() = command("Emergency stop sent.") { client().emergencyStop() }

    private fun command(started: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                if (started != null) message = started
                block()
                refreshStatus()
            } catch (e: OctoPrintException) {
                message = e.message
            }
        }
    }

    // ------------------------------------------------------------------ discovery

    private var discoveryJob: Job? = null

    /** Looks for OctoPrint on the local network for a few seconds. */
    fun discover(context: Context) {
        discoveryJob?.cancel()
        discovered = emptyList()
        discovering = true
        discoveryJob = viewModelScope.launch {
            withTimeoutOrNull(8_000) {
                discoverOctoPrint(context.applicationContext)
                    .catch { e -> message = e.message }
                    .collect { server ->
                        if (discovered.none { it.url == server.url }) discovered = discovered + server
                    }
            }
            discovering = false
            if (discovered.isEmpty()) message = "No OctoPrint found on this network. Enter the printer's address instead."
        }
    }

    companion object {
        const val TEMPERATURE_SPAN_MS = 10 * 60_000L
        private const val TUNING_DELAY_MS = 500L
    }
}
