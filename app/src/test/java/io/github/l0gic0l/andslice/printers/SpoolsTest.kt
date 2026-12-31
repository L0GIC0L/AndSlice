package io.github.l0gic0l.andslice.printers

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.l0gic0l.andslice.engine.SliceResult
import io.github.l0gic0l.andslice.engine.SlotUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SpoolsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val spools = Spools(context)
    private val blue = Spool(name = "Blue", color = "#0000FF", preset = "PLA", left = 50.0)
    private val red = Spool(name = "Red", color = "#FF0000", preset = "PLA")

    private fun result(vararg slots: SlotUse) =
        SliceResult(true, false, null, null, "", 0.0, 0.0, 60.0, 0.0, emptyList(), emptyList(), listOf(1), slots = slots.toList())

    @Test
    fun aSpoolIsInOneSlotWhateverTheNozzle() {
        spools.save(blue)
        spools.save(red)
        spools.place("Kobra 3 Combo 0.4 nozzle", 0, blue.id)
        spools.place("Kobra 3 Combo 0.4 nozzle", 1, red.id)
        assertEquals("Blue", spools.inSlot("Kobra 3 Combo 0.6 nozzle", 0)?.name)
        assertNull(spools.inSlot("Voron", 0))
        spools.place("Kobra 3 Combo 0.6 nozzle", 1, blue.id)
        assertNull(spools.inSlot("Kobra 3 Combo 0.4 nozzle", 0))
        assertEquals("Blue", spools.inSlot("Kobra 3 Combo 0.4 nozzle", 1)?.name)
        // And all of it is still there after a restart.
        val again = Spools(context)
        assertEquals(listOf(blue, red), again.all)
        assertEquals("Blue", again.inSlot("Kobra 3 Combo 0.4 nozzle", 1)?.name)
        again.remove(blue.id)
        assertNull(again.inSlot("Kobra 3 Combo 0.4 nozzle", 1))
    }

    @Test
    fun aPrintTakesFromItsSpools() {
        spools.save(blue)
        spools.save(red)
        spools.place("P", 0, blue.id)
        spools.place("P", 2, red.id)
        val uses = spools.uses("P", result(SlotUse(1, 0.0, 60.0), SlotUse(2, 0.0, 5.0), SlotUse(3, 0.0, 100.0)))
        assertEquals(listOf("Blue", "Red"), uses.map { it.spool.name })
        assertFalse(uses[0].enough)
        assertTrue(uses[1].enough)
        spools.take(uses)
        assertEquals(listOf(0.0, 900.0), spools.all.map { it.left })
        // A result without the slots' shares is of a single one.
        assertEquals(60.0, spools.uses("P", result()).single().grams, 0.0)
    }
}
