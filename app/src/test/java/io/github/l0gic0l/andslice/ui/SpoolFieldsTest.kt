package io.github.l0gic0l.andslice.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import io.github.l0gic0l.andslice.printers.Spool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SpoolFieldsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aNewSpoolIsFullUntilSomethingElseIsEntered() {
        val draft = SpoolDraft(Spool(name = "PLA", color = "#FFFFFF", preset = "PLA"), known = false)
        compose.setContent { MaterialTheme { SpoolFields(draft) {} } }
        compose.onNodeWithText("When full").performTextReplacement("750 g")
        assertEquals(750.0, draft.result!!.left, 0.0)
        compose.onNodeWithText("Left now").performTextReplacement("200")
        compose.onNodeWithText("When full").performTextReplacement("1000")
        assertEquals(listOf(1000.0, 200.0), draft.result!!.let { listOf(it.full, it.left) })
        compose.onNodeWithText("Name").performTextReplacement(" ")
        assertNull(draft.result)
    }
}
