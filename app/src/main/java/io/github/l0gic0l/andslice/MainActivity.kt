package io.github.l0gic0l.andslice

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import io.github.l0gic0l.andslice.ui.AndSliceApp
import io.github.l0gic0l.andslice.ui.motion.AnimationSpeed
import io.github.l0gic0l.andslice.ui.theme.AppLook

class MainActivity : ComponentActivity() {
    private val viewModel: SlicerViewModel by viewModels()
    private val printerViewModel: PrinterViewModel by viewModels()
    private val preferences: PreferencesViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AnimationSpeed.refresh(this)
        // The same recomposer setContent would make, except that animations run at the app's own speed.
        val recomposer = if (AnimationSpeed.inWindow) window.decorView.createLifecycleAwareWindowRecomposer(AnimationSpeed, lifecycle) else null
        setContent(parent = recomposer) {
            AppLook(preferences.look) { AndSliceApp(viewModel, printerViewModel, preferences) }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        AnimationSpeed.refresh(this)
    }

    override fun onStop() {
        super.onStop()
        // The process may not come back; keep the latest plate.
        viewModel.flushAutosave()
    }

    /** Models, archives and projects opened with or shared to the app, or the printer from a notification. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_SHOW_PRINTER, false) == true) {
            printerViewModel.requestShow()
            return
        }
        val uris = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE -> (
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            ).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) viewModel.importModels(this, uris)
    }

    companion object {
        /** Opens the printer screen, as the print notification does. */
        const val EXTRA_SHOW_PRINTER = "show_printer"
    }
}
