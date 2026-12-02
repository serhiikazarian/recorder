package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Input level over the last few seconds, newest on the right, fading out to the left.
 * Slots with no data yet are drawn as dots so the strip never looks empty.
 */
@Composable
fun Waveform(levels: FloatArray, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val bar = 4.dp.toPx()
        val step = bar + 4.dp.toPx()
        val count = (size.width / step).toInt()
        if (count <= 0) return@Canvas
        val midY = size.height / 2
        val right = size.width - (size.width - (count - 1) * step) / 2
        for (i in 0 until count) {
            val index = levels.size - 1 - i
            val level = if (index >= 0) levels[index] else 0f
            // Squared: quiet rooms stay calm, speech stands out.
            val height = max(0.001f, level * level * (size.height - bar))
            val x = right - i * step
            val fade = 1f - (i.toFloat() / count).let { it * it } * 0.85f
            drawLine(
                color = color.copy(alpha = color.alpha * fade * if (index >= 0) 1f else 0.35f),
                start = Offset(x, midY - height / 2),
                end = Offset(x, midY + height / 2),
                strokeWidth = bar,
                cap = StrokeCap.Round,
            )
        }
    }
}
