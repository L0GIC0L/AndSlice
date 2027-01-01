package io.github.l0gic0l.andslice

import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface

/** A text to put on an object. */
data class PlateText(
    val text: String = "",
    /** Height of a capital letter, in mm. */
    val height: Float = 8f,
    /** How far it stands out or sinks in, in mm. */
    val depth: Float = 0.8f,
    val sunk: Boolean = false,
    val bold: Boolean = true,
    /** Degrees it is turned to the left. */
    val angle: Float = 0f,
)

/** Closed contours as NativeEngine.putText takes them: x, y in mm with y up, and the points of each contour. */
class Contours(val points: FloatArray, val sizes: IntArray)

object TextShape {
    private const val UNITS = 200f
    private const val LINE = 1.5f

    /** The outlines of [text] in the phone's own font, which also has the letters of other scripts. Lines are centered. */
    fun of(text: PlateText): Contours {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = UNITS
            typeface = if (text.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
        }
        val capital = Rect().also { paint.getTextBounds("H", 0, 1, it) }.height().coerceAtLeast(1)
        val all = Path()
        text.text.trim().lines().forEachIndexed { i, line ->
            val path = Path()
            paint.getTextPath(line, 0, line.length, 0f, i * capital * LINE, path)
            all.addPath(path)
        }
        // Letters may be drawn with strokes that overlap; together they are one shape.
        val shape = Path().apply { op(all, Path(), Path.Op.UNION) }
        val scale = text.height / capital

        val points = ArrayList<Float>()
        val sizes = ArrayList<Int>()
        var contour = ArrayList<Pair<Float, Float>>()
        fun close() {
            while (contour.size > 1 && contour.first() == contour.last()) contour.removeAt(contour.lastIndex)
            if (contour.size > 2) {
                contour.forEach { (x, y) -> points += x * scale; points += -y * scale }
                sizes += contour.size
            }
            contour = ArrayList()
        }
        // Fraction of the length, x and y of every point. The fraction stands still where the pen is lifted.
        val line = shape.approximate(0.02f * UNITS / text.height.coerceAtLeast(1f))
        var last = -1f
        for (i in 0 until line.size / 3) {
            val point = line[3 * i + 1] to line[3 * i + 2]
            if (contour.isNotEmpty() && line[3 * i] == last && point != contour.last()) close()
            if (contour.isEmpty() || point != contour.last()) contour += point
            last = line[3 * i]
        }
        close()
        return Contours(points.toFloatArray(), sizes.toIntArray())
    }
}
