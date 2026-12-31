package io.github.l0gic0l.andslice.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateMapTest {
    @Test
    fun theFrontIsAtTheBottom() {
        val view = PlateView(0f, 0f, 100f, 50f)
        val size = Size(400f, 300f)
        assertEquals(Offset(0f, 250f), view.toScreen(0f, 0f, size))
        assertEquals(Offset(400f, 50f), view.toScreen(100f, 50f, size))
        val (x, y) = view.toPlate(view.toScreen(30f, 20f, size), size)
        assertEquals(30f, x, 0.01f)
        assertEquals(20f, y, 0.01f)
    }

    @Test
    fun aTapFindsWhatItIsIn() {
        val l = listOf(0f to 0f, 20f to 0f, 20f to 10f, 10f to 10f, 10f to 20f, 0f to 20f)
        assertTrue(contains(l, 5f, 15f))
        assertTrue(contains(l, 15f, 5f))
        assertFalse(contains(l, 15f, 15f))
        assertFalse(contains(l, -1f, 5f))
        assertFalse(contains(emptyList(), 0f, 0f))
    }
}
