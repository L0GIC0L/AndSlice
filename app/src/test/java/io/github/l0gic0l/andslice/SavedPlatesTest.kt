package io.github.l0gic0l.andslice

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import org.junit.Before

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SavedPlatesTest {
    @Before
    fun prepare() = prepareNativeRuntime()

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun aPlateOfTheSameNameIsReplacedOnlyByACompleteOne() {
        val plates = SavedPlates(folder.root)
        plates.save("Hooks", "Kobra", 2, null, now = 1) { it.writeText("old") }
        plates.save("Feet", "Kobra", 1, null, now = 2) { it.writeText("feet") }
        assertThrows(IOException::class.java) { plates.save("Hooks", "Kobra", 3, null, now = 3) { it.writeText("ha"); throw IOException("No space left") } }
        assertEquals(listOf("Feet", "Hooks"), plates.all.map { it.name })
        assertEquals("old", plates.named("hooks")!!.project.readText())

        plates.save(" hooks ", "Kobra", 3, null, now = 4) { it.writeText("new") }
        assertEquals(listOf("hooks" to 3, "Feet" to 1), plates.all.map { it.name to it.objects })
        assertEquals("new", plates.named("Hooks")!!.project.readText())
        assertEquals(2, folder.root.list()!!.size)
    }

    @Test
    fun whatIsNoPlateIsLeftOut() {
        val plates = SavedPlates(folder.root)
        plates.save("Hooks", "Kobra", 2, null) { it.writeText("x") }
        File(folder.root, "broken").mkdirs()
        File(folder.root, "broken/plate.json").writeText("{")
        plates.load()
        assertEquals(listOf("Hooks"), plates.all.map { it.name })
        plates.rename(plates.all.single(), "Coat hooks")
        assertEquals("Coat hooks", plates.all.single().name)
        plates.delete(plates.all.single())
        assertEquals(0, plates.all.size)
    }
}
