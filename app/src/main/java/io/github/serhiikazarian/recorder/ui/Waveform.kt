package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import io.github.serhiikazarian.recorder.LevelScale
import io.github.serhiikazarian.recorder.WaveShape
import io.github.serhiikazarian.recorder.echoPast
import io.github.serhiikazarian.recorder.heatAt
import io.github.serhiikazarian.recorder.ripple
import io.github.serhiikazarian.recorder.waveShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/** How often the recording service adds a new level (RecordingService.LEVEL_INTERVAL_MS). */
private const val LEVEL_STEP_MS = 60

/** A bar's width. */
private val BarWidth = 4.dp

/** The gap from one bar to the next. */
private val BarGap = 4.dp

/**
 * How far in from either side the strip ends, the same on both, so the newest bar stands clear and bright
 * (Serj: "left and right should be indistinguishable or almost indistinguishable").
 */
private val EndInset = 8.dp

/**
 * Over how many bars the strip brightens in at its right end and fades away at its left; heights stay whole, so the
 * ends are flat (Serj: "закругленная по краям, я хочу ровное").
 */
private const val END_BARS = 3f

/** How far the strip dims from its middle to either end, 0 not at all; the right mirrors the left (Serj, 3.09). */
private const val EDGE_DIM = 0.85f

/** How bright a slot with no level yet draws its dot. */
private const val DOT_ALPHA = 0.35f

/** How many colours a hot bar's gradient is built from, tip to tip; odd, so one sits at the heart. */
private const val WARM_STOPS = 9

/** How long the echoed past takes to fade in over its dots, once (Serj: 0.9 s was "too quick"). */
private const val ECHO_FADE_MS = 2_000

/** Over how many bars the echo's fade blends into the heard part, so no seam shows between them (Serj). */
private const val SEAM_BARS = 10f

/**
 * Input level over the last few seconds, newest a little in from the right edge: each new level brightens in there
 * and glides one bar to the left over the 60 ms until the next, so the past runs off to the left
 * (2.51 put now at the centre; Serj: "looks weird and cut in the center", 2.52). Slots with no level yet are dots,
 * so the strip never looks empty. The two ends mirror each other: the same inset and dimming, the oldest bars
 * fading away at the left just as new ones brighten in at the right, at their full height. Heights and colours come
 * from [waveShape], on the take's [scale], heights with a [ripple] so loud talk has peaks and valleys.
 *
 * Only loud sound that holds is coloured: a yellow bar, then orange tips over a yellow heart, then red.
 *
 * Opened midway through a take, the part of the past it never heard ([recordedMs] of sound in all) is echoed from what
 * it has heard ([echoPast]), so it never reads as silence: dots at first, then the echo fades in over them, once.
 *
 * [levels] is only read while drawing and inside the effect below, never during composition,
 * so new levels redraw this strip without recomposing the screen.
 */
@Composable
fun Waveform(
    levels: () -> FloatArray,
    recordedMs: () -> Long,
    scale: LevelScale,
    color: Color,
    modifier: Modifier = Modifier,
) {
    // 1 = the strip still sits one bar to the right of where it is heading, 0 = arrived.
    val glide = remember { Animatable(0f) }
    val recorded by rememberUpdatedState(recordedMs)

    fun shaped(current: FloatArray): Strip {
        val past = echoPast(current, recorded() / LEVEL_STEP_MS)
        return Strip(waveShape(past, scale), echoed = past.size - current.size)
    }

    // Shaped at once, so the first frame already shows the strip; read unobserved, to keep composition out of it.
    var strip by remember { mutableStateOf(Snapshot.withoutReadObservation { shaped(levels()) }) }
    // 1 = the echoed past fully drawn. An echo there from the first frame is simply there.
    val echoIn = remember { Animatable(1f) }
    // How many levels have arrived while in view: the newest bar's count, so each bar keeps its own ripple.
    var newest by remember { mutableLongStateOf(0L) }
    val still = reduceMotion()
    LaunchedEffect(still, scale) {
        var previous: FloatArray? = null
        snapshotFlow { levels() }.collectLatest { current ->
            val isNewSample = previous != null && previous !== current && current.isNotEmpty()
            previous = current
            strip = shaped(current)
            if (isNewSample) newest++
            if (!isNewSample || still) {
                glide.snapTo(0f)
                return@collectLatest
            }
            glide.snapTo(1f)
            glide.animateTo(0f, tween(LEVEL_STEP_MS, easing = EaseSteady))
        }
    }

    LaunchedEffect(still) {
        if (still || strip.echoed > 0) return@LaunchedEffect
        echoIn.snapTo(0f)
        snapshotFlow { strip.echoed > 0 }.first { it }
        echoIn.animateTo(1f, tween(ECHO_FADE_MS, easing = EaseOutSoft))
    }

    Canvas(modifier.clipToBounds()) { drawBars(strip, newest, glide.value, echoIn.value, color) }
}

/** The strip's shape, its first [echoed] bars the echoed past ([echoPast]). */
private class Strip(val shape: WaveShape, val echoed: Int)

/**
 * The strip's bars and dots, [newest] the count of the newest level; [glide] is 1 while they still sit one bar right
 * of where they are heading; [echoIn] how far the echoed bars have faded in over their dots.
 */
private fun DrawScope.drawBars(strip: Strip, newest: Long, glide: Float, echoIn: Float, color: Color) {
    val shape = strip.shape
    val bar = BarWidth.toPx()
    val step = bar + BarGap.toPx()
    val left = EndInset.toPx()
    val right = size.width - left
    val span = right - left
    if (span <= 0f) return
    val midY = size.height / 2
    val last = shape.heights.size - 1
    // Slot 0 holds the newest level, higher slots the past to the left.
    val reach = (span / step).toInt() + 1
    for (slot in 0..reach) {
        val x = right - (slot - glide) * step
        val index = last - slot
        val known = index >= 0
        val height = if (known) shape.heights[index].let { it * ripple(it, newest - slot) } else 0f
        val heat = if (known) shape.heats[index] else 0f
        // Its distance to the closer end, so both ends dim alike: brightness grows over the first few bars in from
        // either end, so the newest flow in and the oldest flow out.
        val toEnd = min(x - left, right - x)
        val grown = smoothstep((toEnd / step + 1) / END_BARS)
        val half = max(0.001f, height * (size.height - bar)) / 2
        val out = (1f - 2f * toEnd / span).coerceIn(0f, 1f)
        val shown = (1f - EDGE_DIM * out * out) * grown
        val fade = if (known && index < strip.echoed) seamed(echoIn, strip.echoed - index) else 1f
        if (fade < 1f) {
            val dot = Offset(x, midY)
            drawLine(color, dot, dot, bar, StrokeCap.Round, alpha = shown * DOT_ALPHA * (1f - fade))
        }
        // The colour runs over the round ends too, so the tips carry the hottest one.
        drawLine(
            brush = paint(color, heat, midY - half - bar / 2, midY + half + bar / 2),
            start = Offset(x, midY - half),
            end = Offset(x, midY + half),
            strokeWidth = bar,
            cap = StrokeCap.Round,
            alpha = shown * fade * if (known) 1f else DOT_ALPHA,
        )
    }
}

/** How far an echoed bar [behind] bars back from the heard part has faded in: the nearest lead, so no seam shows. */
private fun seamed(echoIn: Float, behind: Int): Float =
    echoIn + (1f - echoIn) * (1f - behind / SEAM_BARS).coerceAtLeast(0f)

/** A bar's paint from its top tip to its bottom one: one colour up to yellow, hotter at the tips beyond ([heatAt]). */
private fun paint(color: Color, heat: Float, top: Float, bottom: Float): Brush {
    if (heat <= 1f) return SolidColor(warmed(color, heat))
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
