package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.heat
import io.github.serhiikazarian.recorder.heatAt
import io.github.serhiikazarian.recorder.waveShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.collectLatest

/** How often the recording service adds a new level (RecordingService.LEVEL_INTERVAL_MS). */
private const val LEVEL_STEP_MS = 60

/** How wide the strip fades into each of its edges; the same on both sides. */
private val EdgeFade = 72.dp

/** How many colours a hot bar's gradient is built from, tip to tip; odd, so one sits at the heart. */
private const val WARM_STOPS = 9

/** The heights drawn now and one level ago ([waveShape]): each bar glides from the one to the other. */
private class Shapes(val now: FloatArray, val before: FloatArray = FloatArray(0))

/**
 * Input level over the last few seconds, newest on the right, fading out to the left.
 * Slots with no data yet are drawn as dots so the strip never looks empty. Both ends dissolve
 * into the edges rather than stopping short: new bars emerge from the right, old ones fade away
 * on the left.
 *
 * Each new level arrives every 60 ms; instead of jumping one bar to the left, the strip
 * glides there over that time, the newest bar grows up from the centre line, and the few before it
 * rise to their new heights. The heights come from [waveShape], not straight from the levels.
 *
 * Only the tallest bars are coloured ([heat]): yellow at the tips, then orange over a yellow heart, then red.
 *
 * [levels] is only read while drawing and inside the effect below, never during composition,
 * so new levels arriving 16 times a second redraw this strip without recomposing the screen.
 */
@Composable
fun Waveform(levels: () -> FloatArray, color: Color, modifier: Modifier = Modifier) {
    // 1 = the strip still sits one bar to the right of where it is heading, 0 = arrived.
    val glide = remember { Animatable(0f) }
    // Shaped at once, so the first frame already shows the strip; read unobserved, to keep composition out of it.
    var shapes by remember { mutableStateOf(Snapshot.withoutReadObservation { Shapes(waveShape(levels())) }) }
    val still = reduceMotion()
    LaunchedEffect(still) {
        var previous: FloatArray? = null
        snapshotFlow { levels() }.collectLatest { current ->
            val isNewSample = previous != null && previous !== current && current.isNotEmpty()
            previous = current
            shapes = Shapes(waveShape(current), shapes.now)
            if (!isNewSample || still) {
                glide.snapTo(0f)
                return@collectLatest
            }
            glide.snapTo(1f)
            glide.animateTo(0f, tween(LEVEL_STEP_MS, easing = EaseSteady))
        }
    }

    Canvas(modifier.clipToBounds()) { drawBars(shapes, glide.value, color) }
}

/** The strip's bars, the newest first; [shift] is 1 while they still sit one bar right of where they are heading. */
private fun DrawScope.drawBars(shapes: Shapes, shift: Float, color: Color) {
    val bar = 4.dp.toPx()
    val step = bar + 4.dp.toPx()
    // The newest bar stands half a step in from the right edge, as the oldest does from the left.
    val right = size.width - step / 2
    if (right <= 0f) return
    val count = (right / step).toInt() + 1
    val midY = size.height / 2
    val fade = EdgeFade.toPx()
    val plain = SolidColor(color)
    for (i in 0..count) {
        // The extra bar beyond the left edge only exists while gliding out of view.
        if (i == count && shift == 0f) continue
        val index = shapes.now.size - 1 - i
        val target = if (index >= 0) shapes.now[index] else 0f
        // One level ago the same bar stood a place nearer the end; the newest was not there yet.
        val was = if (index >= 0) shapes.before.getOrElse(shapes.before.size - i) { 0f } else 0f
        val height = was + (target - was) * (1f - shift)
        val half = max(0.001f, height * (size.height - bar)) / 2
        val slot = i - shift
        val x = right - slot * step
        val t = (slot / count).coerceIn(0f, 1f)
        val age = 1f - t * t * 0.85f
        val edge = smoothstep(min(x, size.width - x) / fade)
        val hot = heat(height)
        // The gradient runs over the round ends too, so the tips carry the hottest colour.
        drawLine(
            brush = if (hot > 0f) warmBrush(color, hot, midY - half - bar / 2, midY + half + bar / 2) else plain,
            start = Offset(x, midY - half),
            end = Offset(x, midY + half),
            strokeWidth = bar,
            cap = StrokeCap.Round,
            alpha = age * edge * if (index >= 0) 1f else 0.35f,
        )
    }
}

/** A hot bar's paint from its top tip to its bottom one, coolest at the heart ([heatAt]). */
private fun warmBrush(color: Color, heat: Float, top: Float, bottom: Float): Brush {
    val colors = List(WARM_STOPS) { stop -> warmed(color, heatAt(heat, abs(2f * stop / (WARM_STOPS - 1) - 1f))) }
    return Brush.verticalGradient(colors, startY = top, endY = bottom)
}

/** The colour of a heat step: 0 the bar's own, 1 yellow, 2 orange, 3 and above red, blending in between. */
private fun warmed(color: Color, step: Float): Color = when {
    step <= 1f -> lerp(color, BookmarkYellow, step)
    step <= 2f -> lerp(BookmarkYellow, LoudOrange, step - 1f)
    else -> lerp(LoudOrange, RecordRed, (step - 2f).coerceAtMost(1f))
}

/** 0 below 0 and 1 above 1, easing smoothly in between. */
private fun smoothstep(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c * (3 - 2 * c)
}
