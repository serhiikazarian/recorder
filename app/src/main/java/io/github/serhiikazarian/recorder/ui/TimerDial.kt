package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.DEGREES_PER_MINUTE
import io.github.serhiikazarian.recorder.DIAL_STOPS
import io.github.serhiikazarian.recorder.OTHER_START_MINUTES
import io.github.serhiikazarian.recorder.OTHER_STOP
import io.github.serhiikazarian.recorder.PRESET_MINUTES
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.dialAngle
import io.github.serhiikazarian.recorder.dialTurn
import io.github.serhiikazarian.recorder.freeAngle
import io.github.serhiikazarian.recorder.freeMinutes
import io.github.serhiikazarian.recorder.nearestStop
import io.github.serhiikazarian.recorder.presetAngle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The black ball where the light falls on it, up and to the left. */
private val BallLit = Color(0xFF5E6066)

/** The black ball between its lit side and its shade. */
private val BallMid = Color(0xFF222326)

/** The black ball turned away from the light. */
private val BallShade = Color(0xFF040405)

/** The faint light the ball catches from below, which shows its round lower edge. */
private val BallBounce = Color(0x2EFFFFFF)

/** The pointer line and the time on the knob. */
private val KnobInk = Color(0xFFF4F4F5)

/** The unit under the time on the knob. */
private val KnobInkSoft = Color(0xFF9D9DA6)

/** The knob's radius, as a share of the dial's. */
private const val KNOB = 0.6f

/** Where the ring's words sit, as a share of the dial's radius. */
private const val LABEL_RING = 0.84f

/** Where the marks around the knob begin, as a share of the dial's radius. */
private const val RING_INNER = 0.68f

/** Where the pointer line starts and ends on the knob, as shares of the knob's radius. */
private const val POINTER_FROM = 0.66f
private const val POINTER_TO = 0.9f

/** How far from a stop, in degrees, its word starts to light as the pointer nears. */
private const val LIGHT_REACH = 36f

/** How springy the knob settles on a stop (1 = no bounce). */
private const val SETTLE_DAMPING = 0.52f

/** How briskly the knob settles on a stop. */
private const val SETTLE_STIFFNESS = 260f

/** How far back the knob starts as the dial opens, to swing into place, in degrees. */
private const val WIND_IN = 80f

/** How springy the opening swing is (1 = no bounce). */
private const val WIND_DAMPING = 0.6f

/** How briskly the opening swing goes. */
private const val WIND_STIFFNESS = 110f

/** How fast the ring's words change between the quick choices and the minute scale. */
private const val SCALE_SWAP_MS = 320

/** How fast the old readout rolls away and the new one fades in. */
private const val ROLL_OUT_MS = 160

/** Where the dial opens: 5 minutes. */
private const val FIRST_STOP = 2


/**
 * What the dial is set to: a quick choice (1 to 55 minutes) or, once turned to Other, a free timer
 * of up to 5 hours. Saved, so turning the phone keeps it.
 */
@Stable
class TimerDialState(
    private val stopState: MutableIntState,
    private val freeState: MutableState<Boolean>,
    private val minutesState: MutableIntState,
) {
    /** The stop the pointer is at or nearest to. */
    var stop by stopState
        private set

    /** Turned past the quick choices: the knob sets any time, a minute a click. */
    var free by freeState
        private set

    /** The free timer's minutes. */
    var otherMinutes by minutesState
        private set

    /** The knob's turn in degrees clockwise from 12 o'clock; past 360 for the free timer's extra hours. */
    val angle = Animatable(restingAngle())

    /** Where a finger has turned the knob to; the knob follows. */
    private var target = angle.value

    /** The chosen time, in minutes; null while the pointer is at Other and not yet let go. */
    val minutes: Int? get() = when {
        free -> otherMinutes
        stop == OTHER_STOP -> null
        else -> PRESET_MINUTES[stop]
    }

    private fun restingAngle() = if (free) otherMinutes * DEGREES_PER_MINUTE else DIAL_STOPS[stop]

    /** Swings in from a little way back as the dial opens. */
    suspend fun windIn() {
        angle.snapTo(restingAngle() - WIND_IN)
        angle.animateTo(restingAngle(), spring(WIND_DAMPING, WIND_STIFFNESS))
    }

    /** A finger turned the knob by [degrees]; [tick] for each stop or minute passed. */
    suspend fun turn(degrees: Float, tick: () -> Unit) {
        if (free) {
            target = freeAngle(target + degrees)
            val now = freeMinutes(target)
            if (now != otherMinutes) tick()
            otherMinutes = now
        } else {
            target = presetAngle(target + degrees)
            val now = nearestStop(target)
            if (now != stop) tick()
            stop = now
        }
        angle.snapTo(target)
    }

    /** Let go: the knob settles on the nearest stop or minute. */
    suspend fun release() = settle(stop)

    /** Settles on [index]; reaching Other turns the dial into the free timer. */
    suspend fun settle(index: Int) {
        if (!free) {
            stop = index
            if (index == OTHER_STOP) {
                free = true
                otherMinutes = OTHER_START_MINUTES
            }
        }
        target = restingAngle()
        angle.animateTo(target, spring(SETTLE_DAMPING, SETTLE_STIFFNESS))
    }

    /** The finger came down: the knob stops where it is and follows from there. */
    suspend fun hold() {
        angle.stop()
        target = angle.value
    }
}

/** A dial at 5 minutes, or, given [otherMinutes], already turned to Other and set to that. */
@Composable
fun rememberTimerDial(otherMinutes: Int? = null): TimerDialState {
    val stop = rememberSaveable { mutableIntStateOf(if (otherMinutes != null) OTHER_STOP else FIRST_STOP) }
    val free = rememberSaveable { mutableStateOf(otherMinutes != null) }
    val minutes = rememberSaveable { mutableIntStateOf(otherMinutes ?: OTHER_START_MINUTES) }
    return remember(stop, free, minutes) { TimerDialState(stop, free, minutes) }
}

/**
 * A round black knob shaded like a ball, with plain marks around it, turned with a finger: 1, 3, 5, 15, 30, 55 minutes
 * and Other around it. At Other the ring shows minutes, and each full turn of the knob adds an hour.
 */
@Composable
fun TimerDial(dial: TimerDialState, size: Dp, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    // Still under reduce motion, and in the screen pictures, which show it settled.
    val still = reduceMotion() || LocalInspectionMode.current
    LaunchedEffect(dial) { if (!still) dial.windIn() }
    val tick = remember(haptics, dial) {
        {
            val type = if (dial.free) HapticFeedbackType.SegmentFrequentTick else HapticFeedbackType.SegmentTick
            haptics.performHapticFeedback(type)
        }
    }
    val scale by animateFloatAsState(
        if (dial.free) 1f else 0f,
        tween(SCALE_SWAP_MS, easing = EaseOutSoft),
        label = "scale",
    )
    val words = dialWords()
    val readout = readoutText(dial)
    val label = stringResource(R.string.timer_dial)
    Box(
        modifier
            .size(size)
            .semantics {
                contentDescription = label
                stateDescription = "${readout.big} ${readout.unit}"
            }
            .dialGestures(dial, scope, tick),
        contentAlignment = Alignment.Center,
    ) {
        val ink = DialInk(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.outline)
        Canvas(Modifier.fillMaxSize()) {
            drawRing(words, ink, dial.angle.value, scale)
            drawKnob(dial.angle.value)
        }
        Readout(readout)
    }
}

/** Turning with a finger anywhere on the dial; a tap on the ring turns it to the choice there. */
private fun Modifier.dialGestures(dial: TimerDialState, scope: CoroutineScope, tick: () -> Unit): Modifier = this
    .pointerInput(dial) {
        val centre = Offset(size.width / 2f, size.height / 2f)
        // Near the very centre the angle swings wildly with tiny moves, so it is left alone there.
        val dead = size.width * 0.1f
        var last: Float? = null

        fun angleAt(at: Offset): Float? {
            val d = at - centre
            return if (hypot(d.x, d.y) > dead) dialAngle(d.x, d.y) else null
        }

        detectDragGestures(
            onDragStart = { at ->
                last = angleAt(at)
                scope.launch { dial.hold() }
            },
            onDragEnd = { scope.launch { dial.release() } },
            onDragCancel = { scope.launch { dial.release() } },
        ) { change, _ ->
            change.consume()
            val now = angleAt(change.position)
            val before = last
            if (now != null && before != null) {
                val degrees = dialTurn(before, now)
                scope.launch { dial.turn(degrees, tick) }
            }
            last = now ?: before
        }
    }
    .pointerInput(dial) {
        val centre = Offset(size.width / 2f, size.height / 2f)
        detectTapGestures { at ->
            val d = at - centre
            if (dial.free || hypot(d.x, d.y) < size.width / 2f * KNOB) return@detectTapGestures
            val index = nearestStop(dialAngle(d.x, d.y))
            if (index != dial.stop) tick()
            scope.launch { dial.settle(index) }
        }
    }

/** The words around the ring, measured once: the quick choices, and the minute scale for the free timer. */
private class DialWords(val stops: List<TextLayoutResult>, val minutes: List<TextLayoutResult>)

@Composable
private fun dialWords(): DialWords {
    val measurer: TextMeasurer = rememberTextMeasurer()
    val other = stringResource(R.string.timer_other)
    return remember(measurer, other) {
        val big = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium)
        val small = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
        DialWords(
            stops = PRESET_MINUTES.map { measurer.measure(it.toString(), big) } +
                measurer.measure(other.uppercase(), small),
            minutes = listOf("0", "15", "30", "45").map { measurer.measure(it, small) },
        )
    }
}

/**
 * The big number and its unit pressed into the knob, or the word Other while the pointer rests there.
 * [key] tells which choice it is: the free timer keeps one key, so its minutes change in place.
 */
private data class ReadoutText(val key: Int, val big: String, val unit: String)

@Composable
private fun readoutText(dial: TimerDialState): ReadoutText {
    val key = if (dial.free) -1 else dial.stop
    val minutes = dial.minutes ?: return ReadoutText(key, stringResource(R.string.timer_other), "")
    return if (minutes < 60) {
        ReadoutText(key, minutes.toString(), stringResource(R.string.timer_unit_minutes))
    } else {
        val clock = "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
        ReadoutText(key, clock, stringResource(R.string.timer_unit_hours))
    }
}

/** The readout: quick choices roll in like a counter, up or down with the turn. */
@Composable
private fun Readout(text: ReadoutText) {
    AnimatedContent(
        targetState = text,
        contentKey = { it.key },
        transitionSpec = {
            val up = targetState.key > initialState.key
            val enter = slideInVertically(spring(SETTLE_DAMPING, SETTLE_STIFFNESS)) { if (up) it / 2 else -it / 2 }
            val exit = slideOutVertically(tween(ROLL_OUT_MS)) { if (up) -it / 2 else it / 2 }
            (enter + fadeIn(tween(ROLL_OUT_MS))).togetherWith(exit + fadeOut(tween(ROLL_OUT_MS)))
        },
        label = "readout",
    ) { shown ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                shown.big,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = KnobInk,
                fontSize = if (shown.big.length > 3) 30.sp else 42.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (shown.unit.isNotEmpty()) {
                Text(shown.unit, color = KnobInkSoft, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** A point at [radius] from the centre, [degrees] clockwise from 12 o'clock. */
private fun DrawScope.onDial(degrees: Float, radius: Float): Offset {
    val a = degrees * PI.toFloat() / 180f
    return center + Offset(radius * sin(a), -radius * cos(a))
}

/** The theme's colours for the lines and words around the knob, so they read on light and dark. */
private class DialInk(val strong: Color, val faint: Color)

/** A thin circle around the knob with a mark and a word for each choice, or the minute scale for the free timer. */
private fun DrawScope.drawRing(words: DialWords, ink: DialInk, angle: Float, scale: Float) {
    val r = size.minDimension / 2f
    drawCircle(ink.faint, r * RING_INNER, style = Stroke(r * 0.006f))
    if (scale < 1f) drawStops(words.stops, ink, angle, r, 1f - scale)
    if (scale > 0f) drawMinuteScale(words.minutes, ink, angle, r, scale)
}

/** The quick choices around the ring; the one under the pointer turns red. */
private fun DrawScope.drawStops(words: List<TextLayoutResult>, ink: DialInk, angle: Float, r: Float, alpha: Float) {
    DIAL_STOPS.forEachIndexed { i, at ->
        val lit = (1f - abs(angle - at) / LIGHT_REACH).coerceIn(0f, 1f)
        val colour = lerp(ink.strong.copy(alpha = 0.75f), RecordRed, lit)
        val word = words[i]
        drawText(word, color = colour, topLeft = onDial(at, r * LABEL_RING) - word.half(), alpha = alpha)
        val from = onDial(at, r * RING_INNER)
        val to = onDial(at, r * (RING_INNER + 0.07f))
        drawLine(colour.copy(alpha = alpha), from, to, r * 0.014f, StrokeCap.Round)
    }
}

/** The free timer's ring: a mark a minute, minute numbers, and a red arc for the minutes past the hour. */
private fun DrawScope.drawMinuteScale(
    words: List<TextLayoutResult>,
    ink: DialInk,
    angle: Float,
    r: Float,
    alpha: Float,
) {
    for (m in 0 until 60) {
        val long = m % 5 == 0
        val from = onDial(m * DEGREES_PER_MINUTE, r * (RING_INNER + 0.025f))
        val to = onDial(m * DEGREES_PER_MINUTE, r * (RING_INNER + if (long) 0.08f else 0.045f))
        if (m % 15 != 0) drawLine(ink.faint.copy(alpha = alpha), from, to, r * if (long) 0.01f else 0.006f)
    }
    words.forEachIndexed { i, word ->
        drawText(word, color = ink.strong, topLeft = onDial(i * 90f, r * LABEL_RING) - word.half(), alpha = alpha)
    }
    // The arc runs on the ring; a whole hour shows as a full circle rather than none.
    val sweep = ((angle - 0.01f) % 360f + 0.01f).coerceAtLeast(0f)
    val arcR = r * RING_INNER
    drawArc(
        RecordRed.copy(alpha = alpha),
        startAngle = -90f,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = center - Offset(arcR, arcR),
        size = Size(arcR * 2, arcR * 2),
        style = Stroke(r * 0.018f, cap = StrokeCap.Round),
    )
}

/** The knob as a glossy black ball: a shadow under it, light from the upper left, a gleam and a white pointer. */
private fun DrawScope.drawKnob(angle: Float) {
    val r = size.minDimension / 2f * KNOB
    val drop = center + Offset(0f, r * 0.12f)
    val shade = Brush.radialGradient(
        0.7f to Color.Black.copy(alpha = 0.5f),
        1f to Color.Transparent,
        center = drop,
        radius = r * 1.2f,
    )
    drawCircle(shade, r * 1.2f, drop)
    val lit = center + Offset(-r * 0.35f, -r * 0.45f)
    val body = Brush.radialGradient(0f to BallLit, 0.45f to BallMid, 1f to BallShade, center = lit, radius = r * 1.6f)
    drawCircle(body, r)
    // Light thrown back from below rounds off the lower edge.
    val bounce = center + Offset(0f, r * 1.1f)
    drawCircle(Brush.radialGradient(listOf(BallBounce, Color.Transparent), bounce, r * 0.9f), r)
    // The gleam: a soft patch of light and a small bright spot in it.
    val gleam = center + Offset(-r * 0.38f, -r * 0.48f)
    glow(gleam, r * 0.42f, 0.32f)
    glow(gleam, r * 0.09f, 0.75f)
    drawLine(KnobInk, onDial(angle, r * POINTER_FROM), onDial(angle, r * POINTER_TO), r * 0.045f, StrokeCap.Round)
}

/** A soft round patch of white light at [at], fading out by [radius]. */
private fun DrawScope.glow(at: Offset, radius: Float, strength: Float) {
    val light = Brush.radialGradient(listOf(Color.White.copy(alpha = strength), Color.Transparent), at, radius)
    drawCircle(light, radius, at)
}

/** Half a text layout's size, to centre it on a point. */
private fun TextLayoutResult.half() = Offset(size.width / 2f, size.height / 2f)
