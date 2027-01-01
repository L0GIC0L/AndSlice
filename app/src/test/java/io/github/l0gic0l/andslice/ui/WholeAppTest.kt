package io.github.l0gic0l.andslice.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.l0gic0l.andslice.PlateText
import io.github.l0gic0l.andslice.PreferencesViewModel
import io.github.l0gic0l.andslice.PrinterViewModel
import io.github.l0gic0l.andslice.SlicerViewModel
import io.github.l0gic0l.andslice.data.ThemeMode
import io.github.l0gic0l.andslice.data.UiPrefs
import io.github.l0gic0l.andslice.engine.FakeEngine
import io.github.l0gic0l.andslice.engine.LayerStops
import io.github.l0gic0l.andslice.engine.PreviewInfo
import io.github.l0gic0l.andslice.engine.StopType
import io.github.l0gic0l.andslice.octoprint.FakeHttpServer
import io.github.l0gic0l.andslice.prepareNativeRuntime
import io.github.l0gic0l.andslice.printers.SavedPrinter
import io.github.l0gic0l.andslice.ui.theme.AppLook
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every screen with a [FakeEngine] behind it, on a phone and on a foldable's inner screen. The 3D view stays empty. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h797dp-xhdpi", shadows = [FakeEngine::class])
class WholeAppTest {
    @Before
    fun prepare() = prepareNativeRuntime()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = FakeHttpServer { r ->
        when (r.path) {
            "/api/version" -> 200 to """{"api":"0.1","server":"1.10.2","text":"OctoPrint 1.10.2"}"""
            "/api/printer" -> 200 to """{"temperature":{"tool0":{"actual":214.8,"target":215.0},"bed":{"actual":60.1,"target":60.0}},
                "state":{"text":"Printing","flags":{"printing":true,"paused":false}}}"""
            "/api/job" -> 200 to """{"job":{"file":{"name":"bracket.gcode"}},"progress":{"completion":42.5,"printTime":600,"printTimeLeft":900},"state":"Printing"}"""
            "/api/files/local?recursive=true" -> 200 to """{"files":[
                {"name":"bracket.gcode","path":"bracket.gcode","type":"machinecode","size":4200000,"date":1760000000,"gcodeAnalysis":{"estimatedPrintTime":1500}},
                {"name":"hook.gcode","path":"hook.gcode","type":"machinecode","size":1800000,"date":1759000000,"gcodeAnalysis":{"estimatedPrintTime":2700}}]}"""
            else -> 404 to ""
        }
    }

    private lateinit var vm: SlicerViewModel
    private lateinit var printer: PrinterViewModel

    @After
    fun close() {
        server.close()
        FakeEngine.plate = emptyList()
        FakeEngine.texts.clear()
        FakeEngine.stops = "[]"
    }

    private fun open(theme: ThemeMode = ThemeMode.LIGHT, reduceMotion: Boolean = false) {
        val app = compose.activity.application
        val prefs = PreferencesViewModel(app)
        prefs.changeLook { UiPrefs(theme = theme, dynamicColor = false, reduceMotion = reduceMotion) }
        vm = SlicerViewModel(app)
        printer = PrinterViewModel(app)
        compose.setContent { AppLook(prefs.look) { AndSliceApp(vm, printer, prefs) } }
        until { vm.ready && vm.presets != null }
    }

    private fun until(done: () -> Boolean) {
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); done() }
        compose.waitForIdle()
    }

    private fun tab(name: String) {
        compose.onAllNodes(hasText(name) and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
    }

    private fun addModels() {
        vm.importFiles(listOf("3DBenchy", "Bracket").map { File(compose.activity.cacheDir, "$it.stl").apply { writeText("solid") } })
        until { vm.objects.size == 2 && vm.busyMessage == null && vm.selectedId >= 0 }
    }

    private fun picture(name: String) = captureScreenRoboImage("src/test/screenshots/$name.png")

    private fun tour(name: String, theme: ThemeMode = ThemeMode.LIGHT, reduceMotion: Boolean = false) {
        open(theme, reduceMotion)
        picture("$name-empty")
        addModels()
        picture("$name-plate")
        vm.select(-1)
        tab("Preview")
        until { vm.result != null && !vm.slicing }
        vm.onPreviewInfo(PreviewInfo.parse(FakeEngine.PREVIEW))
        compose.waitForIdle()
        picture("$name-preview")
        tab("Printer")
        picture("$name-offline")
        printer.saveConnection(server.url, "secret")
        until { printer.status != null && printer.files != null }
        picture("$name-printer")
        // The last one is the tab, as the side panel has one of that name too.
        tab("Settings")
        picture("$name-slicing")
        tab("Plate")
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.waitForIdle()
        tab("Calibrate…")
        picture("$name-calibration")
    }

    @Test fun folded() = tour("folded")

    /** Every screen is there at once with Reduce motion on. */
    @Test fun withoutMotion() = tour("still", reduceMotion = true)

    @Test
    fun aToolsPanelComesAndGoes() {
        open()
        addModels()
        vm.transformOpen = true
        compose.waitForIdle()
        compose.onNodeWithText("Center on bed").assertIsDisplayed()
        picture("folded-tool")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Center on bed").assertDoesNotExist()
    }

    @Test
    fun aTextIsPutOnAnObject() {
        open()
        addModels()
        compose.onNodeWithContentDescription("More object tools").performClick()
        compose.onNodeWithText("Add text…").performClick()
        compose.waitForIdle()
        val down = floatArrayOf(0f, 0f, -1f)
        val above = floatArrayOf(100f, 120f, 300f)
        compose.onNode(hasSetTextAction()).performTextInput("Hello")
        vm.onTap(1, above, down)
        until { vm.textPart != 0L && vm.selectedObject?.texts?.size == 1 }
        val first = vm.textPart
        picture("folded-text")
        // A change replaces the one on the object.
        compose.onNodeWithText("Sunk").performClick()
        until { vm.textPart != first && vm.selectedObject?.texts?.singleOrNull()?.sunk == true }
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()
        assertFalse(vm.textOpen)
        // The next one is another text, and the first can be taken away.
        vm.openText(true)
        vm.changeText(PlateText("World"))
        vm.onTap(1, above, down)
        until { vm.selectedObject?.texts?.map { it.text } == listOf("Hello", "World") }
        compose.onNodeWithContentDescription("Remove Hello").performScrollTo().performClick()
        until { vm.selectedObject?.texts?.map { it.text } == listOf("World") }
        // Beside the object nothing changes, and without a text there is nothing to put.
        vm.onTap(1, above, floatArrayOf(0f, 0f, 1f))
        until { vm.message == "Tap the selected object where the text goes." }
        assertEquals(1, vm.selectedObject?.texts?.size)
        vm.openText(false)
        vm.openText(true)
        vm.changeText(PlateText())
        vm.onTap(1, above, down)
        assertEquals("Type the text first, then tap where it goes.", vm.message)
    }

    @Test fun foldedInTheDark() = tour("folded-dark", ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w841dp-h701dp-xhdpi")
    fun unfolded() = tour("unfolded")

    @Test
    @Config(qualifiers = "w701dp-h841dp-xhdpi")
    fun unfoldedUpright() = tour("upright")

    @Test
    fun aPrinterIsChosenFromTheCatalog() {
        open()
        tab("Printer")
        compose.onAllNodesWithContentDescription("Switch printer", useUnmergedTree = true).onFirst().performClick()
        compose.waitForIdle()
        tab("Add printer")
        picture("folded-vendors")
        tab("Custom printer")
        compose.onAllNodesWithText("Custom printer").onFirst().assertIsDisplayed()
        picture("folded-custom")
    }

    /** A Klipper printer halfway through a print, after ten minutes of heating and printing. */
    private fun klipper(scripts: MutableList<String>) = FakeHttpServer { r ->
        when {
            r.path == "/server/info" -> 200 to """{"result":{"klippy_state":"ready","moonraker_version":"v0.9.3","components":[]}}"""
            r.path == "/server/temperature_store" -> {
                val hotend = (0 until 600).map { (25 + it * 1.2).coerceAtMost(220.0) }
                val bed = (0 until 600).map { (25 + it * 0.25).coerceAtMost(60.0) }
                200 to """{"result":{"extruder":{"temperatures":$hotend,"targets":${hotend.indices.map { if (it < 30) 0 else 220 }}},
                    "heater_bed":{"temperatures":$bed,"targets":${bed.map { 60 }}}}}"""
            }
            r.path == "/printer/objects/list" -> 200 to """{"result":{"objects":["exclude_object","gcode_macro LOAD_FILAMENT","gcode_macro CLEAN_NOZZLE"]}}"""
            r.path.startsWith("/printer/objects/query?gcode_move") -> {
                val speed = scripts.lastOrNull { it.startsWith("M220") }?.substringAfter('S')?.toInt() ?: 100
                200 to """{"result":{"status":{"gcode_move":{"speed_factor":${speed / 100.0},"extrude_factor":1.0,"homing_origin":[0,0,-0.02,0]},"fan":{"speed":1.0}}}}"""
            }
            r.path == "/printer/objects/query?exclude_object" -> {
                val skipped = synchronized(scripts) { scripts.filter { it.startsWith("EXCLUDE") }.map { "\"" + it.substringAfter('=') + "\"" } }
                fun box(name: String, x: Int, y: Int, w: Int, h: Int) =
                    """{"name":"$name","polygon":[[$x,$y],[${x + w},$y],[${x + w},${y + h / 2}],[${x + w / 2},${y + h}],[$x,${y + h}]]}"""
                val objects = listOf(
                    box("BRACKET_STL_ID_0_COPY_0", 40, 40, 60, 40), box("BRACKET_STL_ID_0_COPY_1", 40, 100, 60, 40), box("3DBENCHY_STL_ID_1_COPY_0", 130, 60, 40, 70),
                )
                200 to """{"result":{"status":{"exclude_object":{"objects":$objects,"excluded_objects":$skipped,"current_object":"BRACKET_STL_ID_0_COPY_0"}}}}"""
            }
            r.path.startsWith("/printer/objects/query") -> 200 to """{"result":{"status":{"print_stats":{"state":"printing","filename":"bracket.gcode","print_duration":600},
                "virtual_sdcard":{"progress":0.4},"extruder":{"temperature":219.8,"target":220},"heater_bed":{"temperature":60.0,"target":60}}}}"""
            r.path.startsWith("/printer/gcode/script?script=") -> {
                synchronized(scripts) { scripts += java.net.URLDecoder.decode(r.path.substringAfter("script="), "UTF-8") }
                200 to """{"result":"ok"}"""
            }
            else -> 404 to ""
        }
    }

    @Test
    @Config(qualifiers = "w841dp-h1100dp-xhdpi")
    fun aRunningPrintIsTuned() {
        val scripts = mutableListOf<String>()
        val klipper = klipper(scripts)
        try {
            open()
            tab("Printer")
            printer.saveConnection(klipper.url, "")
            until { printer.tuning != null && printer.macros.isNotEmpty() }
            repeat(3) { compose.onNodeWithContentDescription("More speed").performClick() }
            assertEquals(115, printer.tuning?.speedPercent)
            compose.onNodeWithContentDescription("Lower the nozzle").performClick()
            until { synchronized(scripts) { scripts.size } == 2 }
            // Three taps are one command.
            assertEquals(setOf("M220 S115", "SET_GCODE_OFFSET Z_ADJUST=-0.020 MOVE=1"), scripts.toSet())
            picture("tuning")

            // One object is left out, after asking.
            assertEquals(3, printer.plateObjects.size)
            compose.onNodeWithText("BRACKET, copy 2").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(2, scripts.size)
            compose.onNodeWithText("Skip").performClick()
            until { printer.plateObjects.any { it.skipped } }
            assertEquals("EXCLUDE_OBJECT NAME=BRACKET_STL_ID_0_COPY_1", scripts.last())
            compose.onNodeWithText("Skipped").performScrollTo().assertIsDisplayed()
            picture("objects")

            // A macro asks first while the printer prints.
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Clean nozzle"))
            compose.onNodeWithText("Clean nozzle").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(3, scripts.size)
            compose.onNodeWithText("Run").performClick()
            until { synchronized(scripts) { scripts.size } == 4 }
            assertEquals("CLEAN_NOZZLE", scripts.last())
        } finally {
            klipper.close()
        }
    }

    @Test
    fun aPlateIsKeptAndOpenedAgain() {
        open()
        addModels()
        // The name is asked for in a dialog, whose text field never comes to rest under Robolectric.
        assertEquals("3DBenchy", vm.plateName)
        // Robolectric has no 3D view to copy.
        vm.pictureOfPlate = {
            val colors = intArrayOf(0xFF80CBC4.toInt(), 0xFF004D40.toInt())
            Bitmap.createBitmap(IntArray(64 * 64) { colors[(it / 64 / 16 + it % 64 / 16) % 2] }, 64, 64, Bitmap.Config.ARGB_8888)
        }
        vm.keepPlate("Benchy and bracket ")
        until { vm.plates.all.size == 1 && vm.busyMessage == null }
        vm.pictureOfPlate = { null }
        vm.keepPlate("Second")
        until { vm.plates.all.size == 2 && vm.busyMessage == null }
        assertEquals("Second", vm.plateName)
        vm.renamePlate(vm.plates.named("second")!!, "Only for the picture")
        until { vm.plates.named("Only for the picture") != null }

        vm.clearPlate()
        until { vm.objects.isEmpty() && vm.busyMessage == null }
        picture("plates-empty")
        compose.onNodeWithText("Saved plates").performClick()
        compose.waitForIdle()
        picture("plates")
        compose.onNodeWithContentDescription("Options of Only for the picture").performClick()
        compose.waitForIdle()
        picture("plates-menu")
        compose.onNodeWithText("Delete…").performClick()
        compose.waitForIdle()
        assertEquals(2, vm.plates.all.size)
        compose.onNodeWithText("Delete").performClick()
        until { vm.plates.all.size == 1 }

        // Opened and sliced in one go, ready to be sent.
        compose.onNodeWithContentDescription("Options of Benchy and bracket").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Open and slice").performClick()
        until { vm.result != null && !vm.slicing }
        assertEquals(listOf("3DBenchy", "Bracket"), vm.objects.map { it.name })
        assertEquals("Benchy and bracket", vm.plateName)
        // Still there after the next start.
        assertEquals(listOf("Benchy and bracket"), SlicerViewModel(compose.activity.application).run { plates.load(); plates.all.map { it.name } })
    }

    private fun octoPrint(printing: Boolean, takes: Boolean = true) = FakeHttpServer { r ->
        when (r.path) {
            "/api/version" -> 200 to """{"api":"0.1","server":"1.10.2","text":"OctoPrint 1.10.2"}"""
            "/api/printer" -> 200 to """{"temperature":{},"state":{"text":"${if (printing) "Printing" else "Operational"}","flags":{"printing":$printing,"paused":false,"ready":${!printing},"operational":true}}}"""
            "/api/job" -> 200 to """{"job":{"file":{}},"progress":{},"state":"Operational"}"""
            "/api/files/local" -> if (takes) 201 to """{"done":true}""" else 507 to ""
            else -> 404 to ""
        }
    }

    @Test
    fun onePrintGoesToSeveralPrinters() {
        val servers = listOf(octoPrint(false), octoPrint(false), octoPrint(true), octoPrint(false, takes = false))
        try {
            open()
            printer.saveConnection(servers[0].url, "secret")
            val first = printer.active!!
            listOf("Left", "Busy", "Full").forEachIndexed { i, name -> printer.addPrinter(SavedPrinter(name = name, preset = first.preset, url = servers[i + 1].url)) }
            printer.addPrinter(SavedPrinter(name = "Another kind", preset = "Something else", url = servers[1].url))
            printer.setActive(first.id)
            addModels()
            vm.select(-1)
            tab("Preview")
            until { vm.result != null && !vm.slicing }
            compose.onNodeWithText("Print").performClick()
            until { printer.twinStates.size == 3 }
            compose.onNodeWithText("Another kind").assertDoesNotExist()
            // One that prints is not to be had.
            compose.onNodeWithText("Busy").performClick()
            compose.onNodeWithText("Left").performClick()
            compose.onNodeWithText("Full").performClick()
            compose.waitForIdle()
            picture("send-to-several")
            compose.onNodeWithText("Upload and print on 3 printers").performClick()
            until { printer.uploadProgress == null && printer.message != null }
            val sent = servers.map { s -> synchronized(s.requests) { s.requests.filter { it.path == "/api/files/local" && it.method == "POST" } } }
            assertEquals(listOf(1, 1, 0, 1), sent.map { it.size })
            assertTrue(sent[1].single().body.contains("name=\"print\""))
            val message = printer.message!!
            assertTrue(message, message.contains("to ${first.name} and Left and started the prints. Full: "))
        } finally {
            servers.forEach { it.close() }
        }
    }

    @Test
    fun aSpoolThatWillNotLast() {
        open()
        addModels()
        // The dialog has a test of its own: a text field in a dialog never comes to rest under Robolectric.
        val spool = vm.newSpool(0).copy(color = "#D32F2F", left = 20.0)
        vm.spools.save(spool)
        compose.onAllNodesWithContentDescription("Filament 1").onFirst().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("${spool.name} · 20 g").performClick()
        compose.waitForIdle()
        assertEquals("#D32F2F", vm.slotColors[0])
        assertEquals(20.0, vm.spools.inSlot(vm.printer, 0)!!.left, 0.0)
        compose.onNodeWithText("20 g of 1000 g left").assertIsDisplayed()
        picture("spool-slot")
        vm.slice(compose.activity)
        until { vm.result != null && !vm.slicing }
        picture("spool-short")
        vm.countPrint()
        compose.waitForIdle()
        assertEquals(0.0, vm.spools.all.single().left, 0.0)
        compose.onNodeWithText("Counted").assertIsDisplayed()
    }

    @Test
    fun thePrintStopsAtALayer() {
        open()
        vm.importFiles(listOf(File(compose.activity.cacheDir, "3DBenchy.stl").apply { writeText("solid") }))
        until { vm.objects.size == 1 && vm.busyMessage == null }
        tab("Preview")
        until { vm.result != null && !vm.slicing }
        vm.onPreviewInfo(PreviewInfo.parse(FakeEngine.PREVIEW))

        fun stop(layer: Int, choice: String) {
            vm.changeLayerRange(0..layer - 1)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Stop before layer $layer").performClick()
            compose.waitForIdle()
            if (layer == 160) picture("stop-menu")
            compose.onNodeWithText(choice).performClick()
            until { vm.layerStops.stops.any { LayerStops.layer(it.z, vm.result!!.layerZs) == layer - 1 } }
        }
        stop(60, "Pause the print")
        stop(160, "Go on with slot 2")
        assertEquals(listOf(StopType.PAUSE to 12.0, StopType.SLOT to 32.0), vm.layerStops.stops.map { it.type to Math.round(it.z * 10) / 10.0 })
        assertTrue(vm.resultStale)
        // The prime tower has to stand clear of the model for slot 2 as well.
        assertEquals(setOf(1, 2), vm.usedExtruders)
        picture("stops")

        // A touch on a stop goes to its layer, where it can be taken out again.
        compose.onNodeWithText("Before layer 60").performClick()
        compose.waitForIdle()
        assertEquals(59, vm.layerRange.last)
        compose.onNodeWithContentDescription("Change the stop before layer 60").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Remove the stop").performClick()
        until { vm.layerStops.stops.size == 1 }
        assertEquals(2, vm.layerStops.slotBelow(40.0, 1))
        assertEquals(1, vm.layerStops.slotBelow(32.0, 1))
    }
}
