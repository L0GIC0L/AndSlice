package io.github.l0gic0l.andslice.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Grid4x4
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.HorizontalSplit
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import io.github.l0gic0l.andslice.PanelMode
import io.github.l0gic0l.andslice.PreferencesViewModel
import io.github.l0gic0l.andslice.ui.scene.SceneView
import io.github.l0gic0l.andslice.ui.settings.SettingPage
import io.github.l0gic0l.andslice.ui.settings.SettingsScreen
import io.github.l0gic0l.andslice.ui.settings.settingGroup
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the app looks and behaves, as opposed to the slicing settings. */
@Composable
fun AppPreferencesScreen(prefs: PreferencesViewModel, onBack: (() -> Unit)?) {
    var showAbout by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // Turning print notifications on asks Android for them; once refused, its settings page is the way.
    val openNotificationSettings = {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) openNotificationSettings()
    }
    val scales = listOf(1f, 0.75f, 0.5f)
    val samples = listOf(0, 2, 4)
    val turnSpeeds = listOf(0.6f, 1f, 1.6f)
    val scope = rememberCoroutineScope()
    // Cached files, computed off the main thread and again after clearing them.
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(cacheVersion) { cacheBytes = withContext(Dispatchers.IO) { cachedFiles(context).sumOf { it.totalSize() } } }

    val pages = listOf(
        SettingPage(
            "layout", "Layout", "The side panel and foldables", Icons.Rounded.VerticalSplit, 158f,
            groups = listOf(
                settingGroup {
                    pick(
                        "Side panel on large screens",
                        when (prefs.sidePanel) {
                            PanelMode.Half -> "Half of the screen: the plate and all slicing settings beside the 3D view"
                            PanelMode.Narrow -> "The same panel 400 dp wide, on screens 840 dp and wider"
                            PanelMode.Off -> "Profiles in a bar under the plate, as on phones"
                        },
                        Icons.Rounded.VerticalSplit, listOf("Half", "Narrow", "Off"), prefs.sidePanel.ordinal,
                    ) { prefs.sidePanel = PanelMode.entries[it] }
                    toggle(
                        "Resizable side panel",
                        if (prefs.sidePanelWidth > 0f) "Dragged to ${prefs.sidePanelWidth.roundToInt()} dp. Double tap the edge to reset it"
                        else "Drag the edge between the 3D view and the panel; double tap it to reset",
                        Icons.Rounded.SwapHoriz, prefs.resizableSidePanel, enabled = prefs.sidePanel != PanelMode.Off,
                    ) { prefs.resizableSidePanel = it }
                    toggle(
                        "Split at the hinge", "On a half-open foldable, the plate above the hinge and the controls below",
                        Icons.Rounded.HorizontalSplit, prefs.splitWhenFolded,
                    ) { prefs.splitWhenFolded = it }
                },
            ),
        ),
        SettingPage(
            "view", "3D view", "Camera, bed grid and drawing speed", Icons.Rounded.ViewInAr, 225f,
            groups = listOf(
                settingGroup("Camera") {
                    pick(
                        "Projection",
                        if (prefs.orthographic) "Parallel lines stay parallel, as in a technical drawing" else "Far things look smaller, as to the eye",
                        Icons.Rounded.CropFree, listOf("Perspective", "Orthographic"), if (prefs.orthographic) 1 else 0,
                    ) { prefs.orthographic = it == 1 }
                    pick(
                        "Turn speed", "How far a drag turns the view",
                        Icons.Rounded.Speed, listOf("Slow", "Normal", "Fast"), turnSpeeds.indexOf(prefs.turnSpeed).let { if (it < 0) 1 else it },
                    ) { prefs.turnSpeed = turnSpeeds[it] }
                    toggle("Invert up and down", "Dragging up turns the view to look from above", Icons.Rounded.SwapVert, prefs.invertVertical) { prefs.invertVertical = it }
                    toggle("Bed grid", null, Icons.Rounded.Grid4x4, prefs.showGrid) { prefs.showGrid = it }
                },
                settingGroup("Performance") {
                    pick(
                        "Toolpaths in the preview",
                        when (prefs.toolpathDetail) {
                            SceneView.DETAIL_FULL -> "Always their full shape. Slow to turn on big prints"
                            SceneView.DETAIL_SIMPLE -> "Always only their side facing you: a quarter of the GPU work"
                            else -> "Only their side facing you while you turn or zoom, full shapes when you let go"
                        },
                        Icons.Rounded.Layers, listOf("Detailed", "While moving", "Simple"), prefs.toolpathDetail.coerceIn(0, 2),
                    ) { prefs.toolpathDetail = it }
                    pick(
                        "Anti-aliasing", "Smoother edges, for more GPU work on every pixel",
                        Icons.Rounded.BlurOn, listOf("Off", "2×", "4×"), samples.indexOf(prefs.antialiasing).coerceAtLeast(0),
                    ) { prefs.antialiasing = samples[it] }
                    pick(
                        "Resolution", "Lower draws fewer pixels and saves battery; it does not help with many toolpaths",
                        Icons.Rounded.HighQuality, listOf("100%", "75%", "50%"), scales.indexOf(prefs.renderScale).coerceAtLeast(0),
                    ) { prefs.renderScale = scales[it] }
                },
            ),
        ),
        SettingPage(
            "plate", "Plate and slicing", "What is kept, asked and opened", Icons.Rounded.Tune, 292f,
            groups = listOf(
                settingGroup("Plate") {
                    toggle("Ask before clearing the plate", null, Icons.Rounded.DeleteSweep, prefs.confirmClearPlate) { prefs.confirmClearPlate = it }
                    toggle("Keep the plate between sessions", "The plate comes back when the app starts again", Icons.Rounded.Save, prefs.autosavePlate) { prefs.autosavePlate = it }
                },
                settingGroup("Slicing") {
                    toggle("Open the preview after slicing", "Otherwise stay on the plate", Icons.Rounded.Layers, prefs.openPreviewAfterSlicing) { prefs.openPreviewAfterSlicing = it }
                    pick(
                        "Slicing settings open in", "How many of PrusaSlicer's options are shown at first",
                        Icons.Rounded.Tune, listOf("Simple", "Advanced", "Expert"), prefs.settingsMode,
                    ) { prefs.settingsMode = it }
                },
                settingGroup("Storage") {
                    action(
                        "Clear cached files",
                        cacheBytes?.let { "${formatBytes(it)} of imported model copies, camera snapshots and web pages" } ?: "Counting…",
                        Icons.Rounded.CleaningServices,
                    ) {
                        scope.launch {
                            withContext(Dispatchers.IO) { cachedFiles(context).forEach { it.deleteRecursively() } }
                            cacheVersion++
                        }
                    }
                },
            ),
        ),
        SettingPage(
            "printing", "Printing", "Notifications, the camera and the screen", Icons.Rounded.Print, 338f,
            groups = listOf(
                settingGroup("Notifications") {
                    toggle(
                        "Print notifications", "Progress, time left and pause while printing, and an alert when the print ends",
                        Icons.Rounded.Notifications, prefs.printNotifications,
                    ) { on ->
                        prefs.printNotifications = on
                        if (on && !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                            prefs.askedNotificationPermission = true
                            if (Build.VERSION.SDK_INT >= 33) {
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings()
                            }
                        }
                    }
                    toggle(
                        "Camera in the notification", "A snapshot from the printer's camera, once a minute",
                        Icons.Rounded.PhotoCamera, prefs.notificationSnapshots, enabled = prefs.printNotifications,
                    ) { prefs.notificationSnapshots = it }
                },
                settingGroup("Printer screen") {
                    pick(
                        "Camera",
                        when (prefs.cameraMode) {
                            CameraMode.SNAPSHOTS -> "A picture every 2 seconds: a small part of the data of live video"
                            CameraMode.OFF -> "Shown only when you tap it"
                            else -> "Live video. A printer camera can use several GB an hour on Wi-Fi"
                        },
                        Icons.Rounded.Videocam, listOf("Live", "Pictures", "Off"), prefs.cameraMode.coerceIn(0, 2),
                    ) { prefs.cameraMode = it }
                    toggle("Keep the screen on", "While the printer screen is open, e.g. to watch the camera", Icons.Rounded.LightMode, prefs.keepScreenOn) { prefs.keepScreenOn = it }
                },
            ),
        ),
    )
    SettingsScreen(prefs.look, prefs::changeLook, open, { open = it }, onAbout = { showAbout = true }, more = pages, onBack = onBack)

    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
}

/** Files in the app's cache that may go: everything but the G-code of the last slice, which printing and saving use. */
private fun cachedFiles(context: Context): List<File> =
    context.cacheDir.listFiles()?.filter { it.name != "gcode" }.orEmpty()

private fun File.totalSize(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}
