package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.LevelScale
import io.github.serhiikazarian.recorder.WaveShape
import io.github.serhiikazarian.recorder.heatAt
import io.github.serhiikazarian.recorder.ripple
import io.github.serhiikazarian.recorder.waveShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

/** How often the recording service adds a new level (RecordingService.LEVEL_INTERVAL_MS). */
private const val LEVEL_STEP_MS = 60

/** Nanoseconds in a millisecond. */
private const val NANOS_PER_MS = 1_000_000L

/** The newest levels shaped: enough to fill the strip sideways (about 125 bars) with room for its smoothing. */
private const val SHAPED_LEVELS = 160

/** The share of a [Waveform]'s reveal the sweep takes from the newest bar to the oldest; each whips in in the rest. */
private const val REVEAL_SWEEP = 0.5f

/** A bar's width. */
private val BarWidth = 4.dp

/** The gap from one bar to the next. */
private val BarGap = 4.dp

/**
 * How far in from either side the strip ends, the same on both, so the newest bar stands clear and bright
 * (Serj: "left and right should be indistinguishable or almost indistinguishable").
 */
private val EndInset = 8.dp

/** Over how many bars new ones brighten in at the right end, at full height (Serj's pick over a narrowing, 4.49). */
private const val FADE_IN_BARS = 7f

/**
 * Over how many bars the strip fades away at its left end; heights stay whole, so the
 * ends are flat (Serj: "закругленная по краям, я хочу ровное").
 */
private const val END_BARS = 3f

/** How far the strip dims from its middle to either end, 0 not at all; the right mirrors the left (Serj, 3.09). */
private const val EDGE_DIM = 0.85f

/** How bright a slot with no level yet draws its dot. */
private const val DOT_ALPHA = 0.35f

/** How many colours a hot bar's gradient is built from, tip to tip; odd, so one sits at the heart. */
private const val WARM_STOPS = 9

/** How many steps the ends' dimming is laid on in, across the strip; odd, so one sits at the middle. */
private const val MASK_STOPS = 129

/**
 * Input level over the last few seconds, newest a little in from the right edge: each new level brightens in there and
 * the strip glides left at an even pace, about a bar behind the newest ([LiveGlide]), so the past runs off to the left
 * (2.51 put now at the centre; Serj: "looks weird and cut in the center", 2.52). Slots with no level yet are dots, so
 * the strip never looks empty. The two ends mirror each other: the same inset and dimming, the oldest bars fading away
 * at the left just as new ones brighten in at the right, at their full height. Heights and colours come from
 * [waveShape], on the take's [scale], heights with a [ripple] so loud talk has peaks and valleys.
 *
 * Only loud sound that holds is coloured: a yellow bar, then orange tips over a yellow heart, then red.
 *
 * [levels] is only read while drawing and inside the effect below, never during composition,
 * so new levels redraw this strip without recomposing the screen. The bars are drawn once per level and glide as one
 * layer under the ends' dimming, which stays put as a mask: no frame of the glide redraws a bar (Serj: cheaper to
 * draw, never a stutter on weaker phones).
 *
 * [reveal], 0 to 1, read only while drawing, grows the bars in: each whips out of the centre line in turn, from the
 * newest to the oldest (Serj: the waveform's start should settle in gracefully).
 */
@Composable
fun Waveform(
    levels: () -> FloatArray,
    scale: LevelScale,
    color: Color,
    modifier: Modifier = Modifier,
    reveal: () -> Float = { 1f },
) {
    // How many bars the strip still sits to the right of where it rests (LiveGlide), 0 = arrived.
    var behind by remember { mutableFloatStateOf(0f) }
    // Shaped at once, so the first frame already shows the strip; read unobserved, to keep composition out of it.
    var shape by remember { mutableStateOf(Snapshot.withoutReadObservation { waveShape(levels().recent(), scale) }) }
    // How many levels have arrived while in view: the newest bar's count, so each bar keeps its own ripple.
    var newest by remember { mutableLongStateOf(0L) }
    val still = reduceMotion()
    LaunchedEffect(still, scale) {
        val glide = LiveGlide(LEVEL_STEP_MS.toFloat())
        var previous: FloatArray? = null
        snapshotFlow { levels() }.collectLatest { current ->
            val isNewSample = previous != null && previous !== current && current.isNotEmpty()
            previous = current
            shape = waveShape(current.recent(), scale)
            if (isNewSample) newest++
            if (!isNewSample || still) {
                behind = 0f
                return@collectLatest
            }
            // Set with the new shape, so no frame shows it before the strip has moved back by its bar.
            glide.arrive(System.nanoTime() / NANOS_PER_MS)
            behind = glide.behind
            while (behind > 0f) behind = withFrameMillis { glide.at(it) }
        }
    }

    Canvas(
        modifier
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val mask = endsMask(size.width)
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            }
            // Whole pixels only, like the bars: a bar's edges never land between pixels, so they never flicker.
            .graphicsLayer { translationX = (behind * (BarWidth + BarGap).roundToPx()).roundToInt().toFloat() },
    ) { drawBars(shape, newest, color, reveal()) }
}

/** The newest [SHAPED_LEVELS] levels: older ones never reach the screen. */
private fun FloatArray.recent() = if (size <= SHAPED_LEVELS) this else copyOfRange(size - SHAPED_LEVELS, size)

/**
 * The strip's bars and dots where they come to rest, [newest] the count of the newest level, grown in as far as
 * [reveal] says; the glide moves them as one, and [endsMask] dims them.
 */
private fun DrawScope.drawBars(shape: WaveShape, newest: Long, color: Color, reveal: Float) {
    // Bars, gaps and edges on whole pixels (Serj: the strip shimmered as it glided).
    val bar = BarWidth.roundToPx().toFloat()
    val step = (BarWidth + BarGap).roundToPx().toFloat()
    val right = (size.width - EndInset.toPx() - bar / 2).roundToInt() + bar / 2
    val span = right - EndInset.toPx()
    if (span <= 0f) return
    val midY = size.height / 2
    val last = shape.heights.size - 1
    // Slot 0 holds the newest level, higher slots the past to the left; the last few come in as the strip glides.
    val reach = (span / step).toInt() + 1 + MAX_BEHIND_BARS
    for (slot in 0..reach) {
        val x = right - slot * step
        val index = last - slot
        val known = index >= 0
        val grow = if (reveal < 1f) EaseWhip.transform(inTurn(reveal, slot.toFloat() / reach, REVEAL_SWEEP)) else 1f
        // Whipping past full height, a bar stops at the strip's edge rather than lose its tip.
        val height = if (known) shape.heights[index].let { min(it * ripple(it, newest - slot) * grow, 1f) } else 0f
        val heat = if (known) shape.heats[index] else 0f
        val half = max(0.001f, height * (size.height - bar)) / 2
        // The colour runs over the round ends too, so the tips carry the hottest one.
        drawLine(
            brush = paint(color, heat, midY - half - bar / 2, midY + half + bar / 2),
            start = Offset(x, midY - half),
            end = Offset(x, midY + half),
            strokeWidth = bar,
            cap = StrokeCap.Round,
            alpha = if (known) 1f else DOT_ALPHA,
        )
    }
}

/**
 * How bright the strip is at each place across it, [width] wide: by its distance to the closer end, so both ends dim
 * alike, brightness growing over the first few bars in from either end, so the newest flow in and the oldest out.
 */
private fun Density.endsMask(width: Float): Brush {
    val step = (BarWidth + BarGap).roundToPx().toFloat()
    val left = EndInset.toPx()
    val right = width - left
    val span = right - left
    if (span <= 0f) return SolidColor(Color.Transparent)
    val stops = Array(MASK_STOPS) { i ->
        val at = i / (MASK_STOPS - 1f)
        val toLeft = at * width - left
        val toRight = right - at * width
        val toEnd = min(toLeft, toRight)
        val grown = smoothstep((toLeft / step + 1) / END_BARS) * smoothstep((toRight / step + 1) / FADE_IN_BARS)
        val out = (1f - 2f * toEnd / span).coerceIn(0f, 1f)
        at to Color.Black.copy(alpha = (1f - EDGE_DIM * out * out) * grown)
    }
    return Brush.horizontalGradient(*stops)
}

/** A bar's paint from its top tip to its bottom one: its own colour if it has no heat, else hottest at its tips. */
private fun paint(color: Color, heat: Float, top: Float, bottom: Float): Brush {
    if (heat <= 0f) return SolidColor(color)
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
