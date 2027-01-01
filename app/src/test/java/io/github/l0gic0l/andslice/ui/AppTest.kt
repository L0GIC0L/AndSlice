package io.github.l0gic0l.andslice.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.content.edit
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.l0gic0l.andslice.PanelMode
import io.github.l0gic0l.andslice.PreferencesViewModel
import io.github.l0gic0l.andslice.PrinterViewModel
import io.github.l0gic0l.andslice.data.AccentColor
import io.github.l0gic0l.andslice.data.Corners
import io.github.l0gic0l.andslice.data.PaletteStyle
import io.github.l0gic0l.andslice.data.ThemeMode
import io.github.l0gic0l.andslice.data.UiPrefs
import io.github.l0gic0l.andslice.octoprint.FakeHttpServer
import io.github.l0gic0l.andslice.octoprint.FakePrusaLink
import io.github.l0gic0l.andslice.prepareNativeRuntime
import io.github.l0gic0l.andslice.ui.adaptive.Fold
import io.github.l0gic0l.andslice.ui.theme.AppLook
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

/**
 * The screens that do without the native slicing engine, which the tests on this computer cannot load: the app settings and
 * the printer. With -Proborazzi.test.record=true it leaves pictures in src/test/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class AppTest {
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

    private lateinit var prefs: PreferencesViewModel
    private lateinit var printer: PrinterViewModel
    private var showPrinter by mutableStateOf(false)

    @After fun close() = server.close()

    private fun open(look: UiPrefs? = UiPrefs(theme = ThemeMode.LIGHT, dynamicColor = false), fold: Fold = Fold()) {
        prefs = PreferencesViewModel(compose.activity.application)
        printer = PrinterViewModel(compose.activity.application)
        if (look != null) prefs.changeLook { look }
        compose.setContent {
            AppLook(prefs.look, fold) {
                if (showPrinter) PrinterScreen(printer, SnackbarHostState(), onBack = null, onAddPrinter = {}, onRemovePrinter = {}, onOpenWeb = {})
                else AppPreferencesScreen(prefs, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    private fun go(text: String) {
        compose.onAllNodesWithText(text).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun picture(name: String) = captureScreenRoboImage("src/test/screenshots/$name.png")

    private fun tour(name: String, look: UiPrefs) {
        open(look)
        picture("$name-settings")
        for (page in listOf("Look", "3D view", "Printing")) {
            go(page)
            picture("$name-${page.lowercase().replace(' ', '-')}")
            back()
        }
        showPrinter = true
        compose.waitForIdle()
        picture("$name-printer")
        printer.saveConnection(server.url, "secret")
        compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); printer.status != null }
        compose.waitForIdle()
        picture("$name-job")
    }

    @Test fun light() = tour("light", UiPrefs(theme = ThemeMode.LIGHT, dynamicColor = false))

    @Test fun dark() = tour("dark", UiPrefs(theme = ThemeMode.DARK, dynamicColor = false))

    @Test fun ownColors() = tour("own", UiPrefs(theme = ThemeMode.LIGHT, dynamicColor = false, accent = AccentColor.ORANGE))

    @Test fun another() = tour("another", UiPrefs(theme = ThemeMode.DARK, dynamicColor = false, pureBlack = true, accent = AccentColor.TEAL, palette = PaletteStyle.PLAYFUL, corners = Corners.SHARP))

    @Test
    fun aPrusaShowsWhatItDoesAndOnlyWhatCanBeDone() {
        val prusa = FakePrusaLink()
        try {
            open()
            showPrinter = true
            compose.waitForIdle()
            printer.saveConnection(prusa.server.url, "secret")
            compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); printer.status != null && printer.files != null }
            compose.waitForIdle()
            picture("light-prusa")
            assertTrue(compose.onAllNodesWithText("bracket_long_name.bgcode").fetchSemanticsNodes().isNotEmpty())
            for (missing in listOf("Cool down", "Move", "G-code")) compose.onNodeWithText(missing).assertDoesNotExist()
            compose.onNodeWithContentDescription("Emergency stop").assertDoesNotExist()
            prusa.state = "ATTENTION"
            compose.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); printer.status?.message != null }
            compose.waitForIdle()
            compose.onNodeWithText("Filament ran out.").assertExists()
            compose.onNodeWithText("Needs attention").assertExists()
        } finally {
            prusa.close()
        }
    }

    @Test
    fun choicesOfTheEarlierVersionAreCarriedOver() {
        val file = compose.activity.getSharedPreferences(PreferencesViewModel.PREFS, Context.MODE_PRIVATE)
        file.edit { putString("theme", "Dark"); putBoolean("dynamic_color", false) }
        open(look = null)
        // Without wallpaper colors the app had its own.
        assertEquals(UiPrefs(theme = ThemeMode.DARK, dynamicColor = false, accent = AccentColor.ORANGE), prefs.look)
    }

    @Test
    fun aFreshInstallUsesTheWallpaperColors() {
        open(look = null)
        assertEquals(UiPrefs(), prefs.look)
        assertTrue(prefs.look.dynamicColor)
    }

    @Test
    fun settingsChangeTheLookAndAreKept() {
        open()
        go("Look")
        compose.onNodeWithText("Dark").performScrollTo().performClick()
        compose.onNodeWithText("Sharp").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(ThemeMode.DARK, prefs.look.theme)
        assertEquals(Corners.SHARP, prefs.look.corners)
        // As after the app was closed.
        assertEquals(prefs.look, PreferencesViewModel(compose.activity.application).look)
    }

    @Test
    fun accentsWaitForDynamicColorToGoOff() {
        open(UiPrefs(theme = ThemeMode.LIGHT))
        go("Look")
        compose.onNodeWithContentDescription("AndSlice").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Dynamic color").performScrollTo().performClick()
        compose.onNodeWithContentDescription("AndSlice").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(AccentColor.ORANGE, prefs.look.accent)
    }

    @Test
    fun theSearchFindsASettingOfTheAppsOwn() {
        open()
        go("Search settings")
        compose.onNode(hasSetTextAction()).performTextInput("side panel")
        go("Narrow")
        assertEquals(PanelMode.Narrow, prefs.sidePanel)
        picture("light-search")
    }

    @Test
    fun resetKeepsTheOtherSettings() {
        open()
        prefs.showGrid = false
        go("About and reset")
        go("Reset settings")
        compose.onNodeWithText("Reset").performClick()
        compose.waitForIdle()
        assertEquals(UiPrefs(), prefs.look)
        assertFalse(prefs.showGrid)
    }

    @Test
    fun backGoesFromAPageToTheList() {
        open()
        go("Layout")
        compose.onNodeWithText("Split at the hinge").assertIsDisplayed()
        back()
        compose.onNodeWithText("Search settings").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w701dp-h841dp-xhdpi")
    fun settingsKeepClearOfAHingeAcross() {
        // 841 dp at two pixels each, with a hinge of 20 pixels.
        val hinge = Rect(0f, 831f, 1402f, 851f)
        open(fold = Fold(tabletop = true, hinge = hinge))
        go("Look")
        val rows = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().maxOf { it.boundsInWindow.top }
        assertTrue("$rows", rows >= hinge.bottom)
    }
}
