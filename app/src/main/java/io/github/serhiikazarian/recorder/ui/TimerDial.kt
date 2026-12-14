package io.github.serhiikazarian.recorder.ui

import android.os.SystemClock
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
import androidx.compose.animation.using
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.DEGREES_PER_MINUTE
import io.github.serhiikazarian.recorder.DIAL_STOPS
import io.github.serhiikazarian.recorder.DialTicks
import io.github.serhiikazarian.recorder.MAX_TIMED_MINUTES
import io.github.serhiikazarian.recorder.OTHER_START_MINUTES
import io.github.serhiikazarian.recorder.OTHER_STOP
import io.github.serhiikazarian.recorder.PRESET_MINUTES
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.atDialEnd
import io.github.serhiikazarian.recorder.calmTurn
import io.github.serhiikazarian.recorder.dialAngle
import io.github.serhiikazarian.recorder.dialTurn
import io.github.serhiikazarian.recorder.freeAngle
import io.github.serhiikazarian.recorder.heldMinute
import io.github.serhiikazarian.recorder.heldStop
import io.github.serhiikazarian.recorder.nearestStop
import io.github.serhiikazarian.recorder.presetAngle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The black dome at its top, nearest the eye and the light. */
private val DomeLit = Color(0xFF56585E)

/** The dome's slope, a little way down from the top. */
private val DomeMid = Color(0xFF2A2B2F)

/** The dome's steep side. */
private val DomeLow = Color(0xFF0E0E10)

/** The dome's foot, where it meets the plate. */
private val DomeShade = Color(0xFF030304)

/** The readout's digits in the knob. */
private val ReadoutSize = 42.sp

/** The readout's digits when they are longer: hours and minutes. */
private val ReadoutLongSize = 30.sp

/** The pointer line and the time on the knob. */
private val KnobInk = Color(0xFFF4F4F5)

/** The unit under the time on the knob. */
private val KnobInkSoft = Color(0xFF9D9DA6)

/** The gap under the time on the knob, above the screen's edge or its gesture bar. */
private val ReadoutFoot = 4.dp

/** The knob's radius, as a share of the dial's. */
private const val KNOB = 0.62f

/** Where the ring's words sit, as a share of the dial's radius. */
private const val LABEL_RING = 0.87f

/** Where the marks around the knob begin, as a share of the dial's radius. */
private const val RING_INNER = 0.69f

/** How long and how thick the mark at each quick choice is, as shares of the dial's radius. */
private const val MARK_LENGTH = 0.034f
private const val MARK_WIDTH = 0.0125f

/** Where the pointer line starts and ends on the knob, as shares of the knob's radius. */
private const val POINTER_FROM = 0.8f
private const val POINTER_TO = 0.95f

/** How far from a stop, in degrees, its word starts to light as the pointer nears. */
private const val LIGHT_REACH = 16f

/** How springy the knob settles on a stop (1 = no bounce). */
private const val SETTLE_DAMPING = 1f

/** How briskly the knob clicks over to a stop and settles there. */
private const val SETTLE_STIFFNESS = 900f

/** How far the knob leans after the finger while it sits in a stop, as a share of the finger's turn. */
private const val LEAN = 0.2f

/** How far back the knob starts as the dial opens, to swing into place, in degrees. */
private const val WIND_IN = 40f

/** How springy the opening swing is (1 = no bounce). */
private const val WIND_DAMPING = 0.6f

/** How briskly the opening swing goes. */
private const val WIND_STIFFNESS = 110f

/** How fast the knob is knocked on past an end when a finger pushes it there, in degrees a second: a tiny bounce. */
private const val LIMIT_KICK = 70f

/** How springy the knob comes back from that knock (1 = no bounce). */
private const val LIMIT_DAMPING = 0.45f

/** How briskly it comes back. */
private const val LIMIT_STIFFNESS = 700f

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
    /** The stop the knob sits in. */
    var stop by stopState
        private set

    /** Turned past the quick choices: the knob sets any time, a minute a click. */
    var free by freeState
        private set

    /** The free timer's minutes. */
    var otherMinutes by minutesState
        private set

    /** The knob's turn in degrees clockwise from 12 o'clock; the free timer's grows with its minutes. */
    val angle = Animatable(restingAngle())

    /** Where a finger has turned the knob to; the knob follows. */
    private var target = angle.value

    /** The finger is pushing the dial on an end: 1 minute, or the free timer's 5 hours. */
    private var atLimit = false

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

    /**
     * A finger turned the knob by [degrees]; one tick for each stop or minute it clicks to. Among the quick choices
     * the knob sits in its stop, only leans after the finger, and clicks over to the next; the free timer follows the
     * finger. Pushed on an end, 1 minute or 5 hours, it knocks once, a touch past and back.
     */
    suspend fun turn(degrees: Float, feel: DialFeel) {
        val pushed = atDialEnd(free, atLimit, target + degrees)
        val knock = pushed && !atLimit
        atLimit = pushed
        if (free) {
            target = freeAngle(target + degrees)
            val now = heldMinute(otherMinutes, target)
            if (now != otherMinutes) feel.tick()
            otherMinutes = now
        } else {
            target = presetAngle(target + degrees)
            val now = heldStop(stop, target)
            if (now != stop) feel.tick()
            stop = now
        }
        if (knock) feel.limit()
        val to = if (free) target else DIAL_STOPS[stop] + (target - DIAL_STOPS[stop]) * LEAN
        when {
            knock && feel.bounce -> {
                val kick = if (degrees < 0) -LIMIT_KICK else LIMIT_KICK
                angle.animateTo(to, spring(LIMIT_DAMPING, LIMIT_STIFFNESS), initialVelocity = kick)
            }
            // Pushing on, the knob stays put and the knock plays out.
            pushed && !knock -> Unit
            free -> angle.snapTo(to)
            else -> angle.animateTo(to, spring(SETTLE_DAMPING, SETTLE_STIFFNESS))
        }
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

    /** The finger came down: the turn counts from the knob's stop, or, as a free timer, from where it is caught. */
    suspend fun hold() {
        atLimit = false
        if (free) angle.stop()
        target = if (free) angle.value else restingAngle()
    }
}

/** What a turn of the dial feels like: a [tick] per stop or minute, a firmer [limit] at an end, and its [bounce]. */
class DialFeel(val tick: () -> Unit, val limit: () -> Unit, val bounce: Boolean)

/** A dial at 5 minutes, or, given [otherMinutes], already turned to Other and set to that. */
@Composable
fun rememberTimerDial(otherMinutes: Int? = null): TimerDialState {
    val stop = rememberSaveable { mutableIntStateOf(if (otherMinutes != null) OTHER_STOP else FIRST_STOP) }
    val free = rememberSaveable { mutableStateOf(otherMinutes != null) }
    val minutes = rememberSaveable { mutableIntStateOf(otherMinutes ?: OTHER_START_MINUTES) }
    return remember(stop, free, minutes) { TimerDialState(stop, free, minutes) }
}

/**
 * The top half of a black knob shaded like a sphere, standing on the bottom edge, turned with a finger: 1, 3, 5, 15,
 * 30, 55 minutes and Other fan out over it. At Other the ring's minute marks turn with the knob under a red mark,
 * and a sweep across the half dial adds an hour. [width] is the whole dial's; the time on the knob keeps [clear]
 * of the bottom.
 */
@Composable
fun TimerDial(dial: TimerDialState, width: Dp, clear: Dp, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    // Still under reduce motion, and in the screen pictures, which show it settled.
    val still = reduceMotion() || LocalInspectionMode.current
    LaunchedEffect(dial) { if (!still) dial.windIn() }
    val ticks = remember { DialTicks() }
    val feel = remember(haptics, dial, still) {
        DialFeel(
            tick = {
                val type = if (dial.free) HapticFeedbackType.SegmentFrequentTick else HapticFeedbackType.SegmentTick
                if (ticks.due(SystemClock.uptimeMillis())) haptics.performHapticFeedback(type)
            },
            // Firmer than a minute's click: the dial gives no further.
            limit = { haptics.performHapticFeedback(HapticFeedbackType.Reject) },
            bounce = !still,
        )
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
            .size(width, width / 2)
            // Turning near the screen's sides must not start the back swipe.
            .systemGestureExclusion()
            .semantics {
                contentDescription = label
                stateDescription = "${readout.big} ${readout.unit}"
            }
            .dialGestures(dial, scope, feel),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val ink = DialInk(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.outline)
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            drawRing(words, ink, dial.angle.value, scale)
            drawKnob(dial.angle.value, pointer = 1f - scale)
        }
        Readout(readout, Modifier.padding(bottom = clear + ReadoutFoot))
    }
}

/** Turning with a finger anywhere on the dial; a tap on the ring turns it to the choice there. */
private fun Modifier.dialGestures(dial: TimerDialState, scope: CoroutineScope, feel: DialFeel): Modifier = this
    .pointerInput(dial) {
        val hub = Offset(size.width / 2f, size.height.toFloat())
        val knob = size.height * KNOB
        var last = 0f
        detectDragGestures(
            onDragStart = { at ->
                last = dialAngle(at.x - hub.x, at.y - hub.y)
                scope.launch { dial.hold() }
            },
            onDragEnd = { scope.launch { dial.release() } },
            onDragCancel = { scope.launch { dial.release() } },
        ) { change, _ ->
            change.consume()
            val d = change.position - hub
            val now = dialAngle(d.x, d.y)
            val degrees = calmTurn(dialTurn(last, now), hypot(d.x, d.y) / knob)
            last = now
            scope.launch { dial.turn(degrees, feel) }
        }
    }
    .pointerInput(dial) {
        val hub = Offset(size.width / 2f, size.height.toFloat())
        detectTapGestures { at ->
            val d = at - hub
            if (dial.free || hypot(d.x, d.y) < size.height * KNOB) return@detectTapGestures
            val index = nearestStop(dialAngle(d.x, d.y))
            if (index != dial.stop) feel.tick()
            scope.launch { dial.settle(index) }
        }
    }

/** The words around the ring, measured once: the quick choices and Other. */
@Composable
private fun dialWords(): List<TextLayoutResult> {
    val measurer = rememberTextMeasurer()
    val other = stringResource(R.string.timer_other)
    return remember(measurer, other) {
        val big = NameType.copy(fontWeight = FontWeight.Medium)
        val small = SmallType.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
        PRESET_MINUTES.map { measurer.measure(it.toString(), big) } + measurer.measure(other.uppercase(), small)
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
private fun Readout(text: ReadoutText, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        contentKey = { it.key },
        transitionSpec = {
            val up = targetState.key > initialState.key
            val enter = slideInVertically(spring(SETTLE_DAMPING, SETTLE_STIFFNESS)) { if (up) it / 2 else -it / 2 }
            val exit = slideOutVertically(tween(ROLL_OUT_MS)) { if (up) -it / 2 else it / 2 }
            val roll = (enter + fadeIn(tween(ROLL_OUT_MS))).togetherWith(exit + fadeOut(tween(ROLL_OUT_MS)))
            // The free timer's time changes in place, so its box takes the new width at once: grown slowly, it cut
            // off the right of a longer time (59 min to 1:00 h).
            if (targetState.key == initialState.key) roll using null else roll
        },
        label = "readout",
    ) { shown ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                shown.big,
                style = Digits,
                color = KnobInk,
                fontSize = if (shown.big.length > 3) ReadoutLongSize else ReadoutSize,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (shown.unit.isNotEmpty()) {
                Text(shown.unit, color = KnobInkSoft, style = SmallType, maxLines = 1)
            }
        }
    }
}

/** The dial's centre, the middle of the canvas's bottom edge: only the top half of the dial shows. */
private val DrawScope.hub: Offset
    get() = Offset(size.width / 2f, size.height)

/** A point at [radius] from the hub, [degrees] clockwise from 12 o'clock. */
private fun DrawScope.onDial(degrees: Float, radius: Float): Offset {
    val a = degrees * PI.toFloat() / 180f
    return hub + Offset(radius * sin(a), -radius * cos(a))
}

/** The theme's colours for the lines and words around the knob, so they read on light and dark. */
private class DialInk(val strong: Color, val faint: Color)

/** A thin arc around the knob with a mark and a word for each choice, or the minute marks for the free timer. */
private fun DrawScope.drawRing(words: List<TextLayoutResult>, ink: DialInk, angle: Float, scale: Float) {
    val r = size.height
    drawCircle(ink.faint, r * RING_INNER, hub, style = Stroke(r * 0.004f))
    if (scale < 1f) drawStops(words, ink, angle, r, 1f - scale)
    if (scale > 0f) drawMinuteMarks(ink, angle, r, scale)
}

/** The quick choices around the ring; the one under the pointer turns red. */
private fun DrawScope.drawStops(words: List<TextLayoutResult>, ink: DialInk, angle: Float, r: Float, alpha: Float) {
    DIAL_STOPS.forEachIndexed { i, at ->
        val lit = (1f - abs(angle - at) / LIGHT_REACH).coerceIn(0f, 1f)
        val colour = lerp(ink.strong.copy(alpha = 0.75f), RecordRed, lit)
        val word = words[i]
        drawText(word, color = colour, topLeft = onDial(at, r * LABEL_RING) - word.half(), alpha = alpha)
        val from = onDial(at, r * RING_INNER)
        val to = onDial(at, r * (RING_INNER + MARK_LENGTH))
        drawLine(colour.copy(alpha = alpha), from, to, r * MARK_WIDTH, StrokeCap.Round)
    }
}

/**
 * The free timer's ring: a mark a minute, turning with the knob under a red mark that stays at the top. It has no
 * marks past 1 minute and 5 hours, so the scale ends where the knob does.
 */
private fun DrawScope.drawMinuteMarks(ink: DialInk, angle: Float, r: Float, alpha: Float) {
    val top = (angle / DEGREES_PER_MINUTE).roundToInt()
    // Enough minutes either side of the top to fill the half dial that shows.
    val reach = (90f / DEGREES_PER_MINUTE).toInt() + 1
    for (m in max(1, top - reach)..min(MAX_TIMED_MINUTES, top + reach)) {
        val long = m % 5 == 0
        val at = angle - m * DEGREES_PER_MINUTE
        val from = onDial(at, r * (RING_INNER + 0.017f))
        val to = onDial(at, r * (RING_INNER + if (long) 0.05f else 0.03f))
        val colour = if (long) ink.strong else ink.faint
        drawLine(colour.copy(alpha = alpha), from, to, r * if (long) 0.008f else 0.005f)
    }
    val from = onDial(0f, r * (RING_INNER + 0.075f))
    val to = onDial(0f, r * (RING_INNER + 0.075f + MARK_LENGTH))
    drawLine(RecordRed.copy(alpha = alpha), from, to, r * MARK_WIDTH, StrokeCap.Round)
}

/**
 * The knob as half a black sphere standing on the bottom edge: lit from above, dark round its foot. Its white
 * line shows as far as [pointer]: it points at a quick choice, and the free timer has none.
 */
private fun DrawScope.drawKnob(angle: Float, pointer: Float) {
    val r = size.height * KNOB
    // The shadow starts at the dome's foot and falls away from the light.
    val cast = hub + Offset(r * 0.05f, r * 0.08f)
    val shadow = Brush.radialGradient(
        0.82f to Color.Black.copy(alpha = 0.6f),
        1f to Color.Transparent,
        center = cast,
        radius = r * 1.12f,
    )
    drawCircle(shadow, r * 1.12f, cast)
    // The top is nearest the eye and the light; the sides fall dark all round, most on the far side.
    val body = Brush.radialGradient(
        0f to DomeLit,
        0.42f to DomeMid,
        0.8f to DomeLow,
        1f to DomeShade,
        center = hub + Offset(-r * 0.16f, -r * 0.22f),
        radius = r * 1.22f,
    )
    drawCircle(body, r, hub)
    // A wide soft sheen on the lit slope, with a brighter patch in it.
    sheen(hub + Offset(-r * 0.3f, -r * 0.4f), r * 0.62f, 0.2f, r)
    sheen(hub + Offset(-r * 0.34f, -r * 0.44f), r * 0.2f, 0.28f, r)
    // A hairline of light where the lit side meets the plate.
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.28f),
        0.5f to Color.Transparent,
        start = hub - Offset(r * 0.7f, r * 0.7f),
        end = hub + Offset(r * 0.5f, r * 0.5f),
    )
    drawCircle(rim, r * 0.994f, hub, style = Stroke(r * 0.012f))
    val ink = KnobInk.copy(alpha = pointer)
    drawLine(ink, onDial(angle, r * POINTER_FROM), onDial(angle, r * POINTER_TO), r * 0.03f, StrokeCap.Round)
}

/** A soft patch of white light at [at], fading out by [radius], drawn only on the knob, of radius [knob]. */
private fun DrawScope.sheen(at: Offset, radius: Float, strength: Float, knob: Float) {
    val light = Brush.radialGradient(listOf(Color.White.copy(alpha = strength), Color.Transparent), at, radius)
    drawCircle(light, knob, hub)
}

/** Half a text layout's size, to centre it on a point. */
private fun TextLayoutResult.half() = Offset(size.width / 2f, size.height / 2f)
