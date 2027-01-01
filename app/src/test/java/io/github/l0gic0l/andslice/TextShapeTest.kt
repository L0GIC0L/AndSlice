package io.github.l0gic0l.andslice

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class TextShapeTest {
    @Before
    fun prepare() = prepareNativeRuntime()

    private fun of(text: String, height: Float = 10f) = TextShape.of(PlateText(text, height))

    /** The size of the area inside an odd number of contours, for contours that do not cross. */
    private fun areas(c: Contours): List<Double> {
        var at = 0
        return c.sizes.map { n ->
            val p = (0 until n).map { c.points[2 * (at + it)].toDouble() to c.points[2 * (at + it) + 1].toDouble() }
            at += n
            abs(p.indices.sumOf { i -> val (a, b) = p[i] to p[(i + 1) % n]; a.first * b.second - b.first * a.second } / 2)
        }
    }

    @Test
    fun lettersHaveTheirHolesAndDots() {
        assertEquals(listOf(1, 2, 3, 2, 5), listOf("H", "O", "8", "i", "Ho!").map { of(it).sizes.size })
        val (ring, hole) = areas(of("O")).sortedDescending()
        assertTrue("$ring $hole", ring > 1.3 * hole && ring > 50)
    }

    @Test
    fun aCapitalIsAsTallAsAskedAndUpright() {
        val h = of("H", 12f)
        val ys = h.points.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(12f, ys.max() - ys.min(), 0.15f)
        assertEquals(0f, ys.min(), 0.15f)
        // An L has its foot at the bottom.
        val l = of("L")
        val low = l.points.toList().chunked(2).filter { it[1] < 0.5f }.map { it[0] }
        val high = l.points.toList().chunked(2).filter { it[1] > 9.5f }.map { it[0] }
        assertTrue(low.max() > high.max() + 2)
    }

    @Test
    fun linesGoBelowEachOther() {
        val two = of("H\nH", 10f)
        assertEquals(2, two.sizes.size)
        val ys = two.points.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(25f, ys.max() - ys.min(), 0.3f)
        assertEquals(0, of("  ").sizes.size)
    }
}
