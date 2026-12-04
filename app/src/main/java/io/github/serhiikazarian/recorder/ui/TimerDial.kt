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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The dark ring around the knob, lit from above: its top edge. */
private val BezelTop = Color(0xFF1C1D20)

/** The dark ring's bottom edge, catching a little light as a recessed surface does. */
private val BezelBottom = Color(0xFF3B3D42)

/** The thin polished edge around the whole dial. */
private val ChromeLight = Color(0xFFF6F7F9)

/** The polished edge in shade. */
private val ChromeDark = Color(0xFF6E7279)

/** Engraved marks and words on the dark ring. */
private val Engraving = Color(0xFFB4B8BF)

/** The deep channel between the ring and the knob. */
private val Groove = Color(0xFF09090A)

/** The brushed aluminium knob where it catches the light. */
private val MetalLight = Color(0xFFF4F5F7)

/** The knob's aluminium between highlights. */
private val MetalMid = Color(0xFFC4C7CC)

/** The knob's aluminium turned away from the light. */
private val MetalDark = Color(0xFF969AA1)

/** The knob's bevelled edge at the top. */
private val RimTop = Color(0xFFFCFCFD)

/** The knob's bevelled edge at the bottom. */
private val RimBottom = Color(0xFF73777E)

/** The time pressed into the knob's face. */
private val ReadoutInk = Color(0xFF3A3D43)

/** The light edge under pressed-in letters, which makes them look stamped into metal. */
private val ReadoutEmboss = Color(0xCCFFFFFF)

/** The knob's radius, as a share of the dial's. */
private const val KNOB = 0.62f

/** Where the ring's words sit, as a share of the dial's radius. */
private const val LABEL_RING = 0.845f

/** Where the ring's inner edge is, as a share of the dial's radius. */
private const val RING_INNER = 0.7f

/** Where the red pointer sits on the knob, as a share of the knob's radius. */
private const val POINTER_AT = 0.78f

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

/** Grip lines around the knob's edge. */
private const val KNURLS = 90

/** Fine brushed circles on the knob's face. */
private const val BRUSH_RINGS = 36

/**
 * What the dial is set to: a quick choice (1, 2, 5 minutes) or, once turned to Other, a free timer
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

/** A dial at 2 minutes, or, given [otherMinutes], already turned to Other and set to that. */
@Composable
fun rememberTimerDial(otherMinutes: Int? = null): TimerDialState {
    val stop = rememberSaveable { mutableIntStateOf(if (otherMinutes != null) OTHER_STOP else 1) }
    val free = rememberSaveable { mutableStateOf(otherMinutes != null) }
    val minutes = rememberSaveable { mutableIntStateOf(otherMinutes ?: OTHER_START_MINUTES) }
    return remember(stop, free, minutes) { TimerDialState(stop, free, minutes) }
}

/**
 * A round aluminium knob in a dark ring, turned with a finger like a hi-fi selector: 1, 2, 5 minutes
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
        Canvas(Modifier.fillMaxSize()) {
            drawBezel(words, dial.angle.value, scale)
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
        val big = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold)
        val small = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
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
    val emboss = Shadow(ReadoutEmboss, Offset(0f, 2f), blurRadius = 0f)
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
                style = TextStyle(fontFeatureSettings = "tnum", shadow = emboss),
                color = ReadoutInk,
                fontSize = if (shown.big.length > 3) 30.sp else 44.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (shown.unit.isNotEmpty()) {
                Text(shown.unit, style = TextStyle(shadow = emboss), color = ReadoutInk, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** A point at [radius] from the centre, [degrees] clockwise from 12 o'clock. */
private fun DrawScope.onDial(degrees: Float, radius: Float): Offset {
    val a = degrees * PI.toFloat() / 180f
    return center + Offset(radius * sin(a), -radius * cos(a))
}

/** The dark recessed ring with its chrome edge, engraved marks and words, and the deep groove inside it. */
private fun DrawScope.drawBezel(words: DialWords, angle: Float, scale: Float) {
    val r = size.minDimension / 2f
    drawCircle(Brush.verticalGradient(listOf(ChromeLight, ChromeDark)), r)
    drawCircle(Brush.verticalGradient(listOf(BezelTop, BezelBottom)), r * 0.975f)
    drawCircle(Groove, r * RING_INNER)
    if (scale < 1f) drawStops(words.stops, angle, r, 1f - scale)
    if (scale > 0f) drawMinuteScale(words.minutes, angle, r, scale)
}

/** The quick choices around the ring; the one under the pointer lights red. */
private fun DrawScope.drawStops(words: List<TextLayoutResult>, angle: Float, r: Float, alpha: Float) {
    DIAL_STOPS.forEachIndexed { i, at ->
        val lit = (1f - abs(angle - at) / LIGHT_REACH).coerceIn(0f, 1f)
        val word = words[i]
        val spot = onDial(at, r * LABEL_RING)
        drawText(
            word,
            color = lerp(Engraving, RecordRedLight, lit),
            topLeft = spot - word.half(),
            alpha = alpha,
        )
        // A small lamp between the word and the groove, glowing when chosen.
        val lamp = onDial(at, r * (RING_INNER + 0.035f))
        drawCircle(Color.Black.copy(alpha = 0.6f * alpha), r * 0.022f, lamp)
        drawCircle(RecordRed.copy(alpha = lit * alpha), r * 0.016f, lamp)
    }
}

/** The free timer's ring: a mark a minute, minute numbers, and a red arc for the minutes past the hour. */
private fun DrawScope.drawMinuteScale(words: List<TextLayoutResult>, angle: Float, r: Float, alpha: Float) {
    for (m in 0 until 60) {
        val long = m % 5 == 0
        val from = onDial(m * DEGREES_PER_MINUTE, r * (RING_INNER + 0.03f))
        val to = onDial(m * DEGREES_PER_MINUTE, r * (RING_INNER + if (long) 0.085f else 0.05f))
        if (m % 15 != 0) drawLine(Engraving.copy(alpha = alpha * if (long) 0.9f else 0.45f), from, to, r * 0.009f)
    }
    words.forEachIndexed { i, word ->
        val spot = onDial(i * 90f, r * LABEL_RING)
        drawText(word, color = Engraving, topLeft = spot - word.half(), alpha = alpha)
    }
    // The arc runs in the groove; a whole hour shows as a full ring rather than none.
    val sweep = ((angle - 0.01f) % 360f + 0.01f).coerceAtLeast(0f)
    val band = r * 0.035f
    val arcR = r * (RING_INNER - 0.035f)
    drawArc(
        RecordRed.copy(alpha = alpha),
        startAngle = -90f,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = center - Offset(arcR, arcR),
        size = Size(arcR * 2, arcR * 2),
        style = Stroke(band),
    )
}

/** The brushed aluminium knob: a soft shadow, a bevelled grip edge, a brushed face and a glowing red pointer. */
private fun DrawScope.drawKnob(angle: Float) {
    val r = size.minDimension / 2f * KNOB
    drawCircle(
        Brush.radialGradient(
            0.8f to Color.Black.copy(alpha = 0.55f),
            1f to Color.Transparent,
            center = center + Offset(0f, r * 0.08f),
            radius = r * 1.14f,
        ),
        r * 1.14f,
        center + Offset(0f, r * 0.08f),
    )
    drawCircle(Brush.verticalGradient(listOf(RimTop, RimBottom), center.y - r, center.y + r), r)
    rotate(angle) {
        for (i in 0 until KNURLS) {
            val a = i * 360f / KNURLS
            drawLine(Color.Black.copy(alpha = 0.16f), onDial(a, r * 0.93f), onDial(a, r * 0.995f), 1.2f)
        }
    }
    val face = r * 0.92f
    // Brushed metal throws two crossed highlights that stay with the light while the knob turns.
    val metal = listOf(MetalMid, MetalLight, MetalDark, MetalLight)
    drawCircle(Brush.sweepGradient(metal + metal + MetalMid, center), face)
    for (i in 1..BRUSH_RINGS) {
        val shade = if (i % 2 == 0) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f)
        drawCircle(shade, face * i / BRUSH_RINGS, style = Stroke(1f))
    }
    // A soft dome of light from above.
    drawCircle(
        Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.35f),
            1f to Color.Transparent,
            center = center + Offset(0f, -face * 0.55f),
            radius = face * 1.1f,
        ),
        face,
    )
    drawCircle(Color.Black.copy(alpha = 0.12f), face, style = Stroke(1.5f))
    drawPointer(onDial(angle, r * POINTER_AT), r * 0.075f)
}

/** A glossy red lamp set into the knob, with a soft glow around it. */
private fun DrawScope.drawPointer(at: Offset, p: Float) {
    val glow = p * 2.6f
    drawCircle(Brush.radialGradient(listOf(RecordRed.copy(alpha = 0.45f), Color.Transparent), at, glow), glow, at)
    drawCircle(Color.Black.copy(alpha = 0.35f), p * 1.22f, at + Offset(0f, -p * 0.12f))
    drawCircle(Brush.verticalGradient(listOf(RecordRedLight, RecordRed, RecordRedDeep), at.y - p, at.y + p), p, at)
    drawCircle(Color.White.copy(alpha = 0.7f), p * 0.32f, at + Offset(-p * 0.3f, -p * 0.35f))
}

/** Half a text layout's size, to centre it on a point. */
private fun TextLayoutResult.half() = Offset(size.width / 2f, size.height / 2f)
