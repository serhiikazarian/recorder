package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/** The grid the shapes below are drawn on, as in the icon files: 24 units a side. */
private const val GLYPH_GRID = 24f

/** How round the sign's corners are, in grid units; the shapes below are drawn smaller by this much. */
private const val GLYPH_ROUND = 1f

/** The play triangle, cut down the middle into two halves of four corners each: x then y. */
private val PlayShape = floatArrayOf(
    9f, 5.5f, 14f, 8.63f, 14f, 15.37f, 9f, 18.5f,
    14f, 8.63f, 19.39f, 12f, 19.39f, 12f, 14f, 15.37f,
)

/** The two pause bars those halves turn into, corner for corner. */
private val PauseShape = floatArrayOf(
    7f, 6f, 9.5f, 6f, 9.5f, 18f, 7f, 18f,
    14.5f, 6f, 17f, 6f, 17f, 18f, 14.5f, 18f,
)

/**
 * The play sign turning into the pause sign: the triangle parts down the middle and each half squares up
 * into a bar. [toPause] is how far along it is, 0 = play, 1 = pause. At rest it matches the icon files.
 */
@Composable
internal fun PlayPauseGlyph(toPause: Float, tint: Color, modifier: Modifier = Modifier) {
    val path = remember { Path() }
    Canvas(modifier) {
        val unit = size.minDimension / GLYPH_GRID
        path.rewind()
        for (corner in 0 until PlayShape.size / 2) {
            val x = between(PlayShape[2 * corner], PauseShape[2 * corner], toPause) * unit
            val y = between(PlayShape[2 * corner + 1], PauseShape[2 * corner + 1], toPause) * unit
            if (corner % 4 == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (corner % 4 == 3) path.close()
        }
        // Filled, then outlined with round joins: that rounds every corner.
        drawPath(path, tint)
        drawPath(path, tint, style = Stroke(2f * GLYPH_ROUND * unit, join = StrokeJoin.Round))
    }
}

/** The point [fraction] of the way from [from] to [to]. */
private fun between(from: Float, to: Float, fraction: Float) = from + (to - from) * fraction
