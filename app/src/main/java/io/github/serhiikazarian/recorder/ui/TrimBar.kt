package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.formatClock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How fast the time tag above the playback line fades in and out. */
private const val TAG_FADE_MS = 160

/** How fast the bars around the dot stir as a drag starts. */
private const val RIPPLE_RISE_MS = 180

/** How slowly the stirred bars calm down after a drag. */
private const val RIPPLE_FADE_MS = 420

/** The white handles' size; also how far the bar is inset at each end, so a handle never leaves it. */
private val HandleRadius = 11.dp

/** The red playback dot's size. */
private val DotRadius = 7.dp

/** How thick the bar under the waveform is. */
private val TrackHeight = 6.dp

/** The line down from the playback dot: bolder than the handles' lines, so it reads at a glance. */
private val PlayheadWidth = 3.dp

/** The flag at the top of the playback line that shows its time, and the room kept for it. */
private val FlagHeight = 20.dp
private val FlagPadding = 7.dp
private val FlagSpace = FlagHeight + 4.dp

/** How long the waveform takes to grow in once it has been read. */
private const val REVEAL_MS = 520

/** The share of that time the sweep takes from the first bar to the last; each bar grows in the rest. */
private const val REVEAL_SWEEP = 0.45f

/** How long the playback dot takes to glide back onto a handle that was moved past it. */
private const val RETURN_MS = 280

/** How long the playback dot takes to fade in as playback opens, and out as it closes. */
private const val DOT_FADE_MS = 200

/** How far either side of a dragged dot the bars lift, and how far its red glow spreads. */
private val LiftReach = 16.dp
private val GlowReach = 8.dp

/** How much the loudest bar right under a dragged dot grows. */
private const val RIPPLE_LIFT = 0.24f

/** How far the bars right beside a dragged dot turn towards its red. */
private const val GLOW_STRENGTH = 0.5f

/** The share of the red glow that depends on loudness; the rest depends only on nearness to the dot. */
private const val GLOW_LOUDNESS = 0.3f

internal enum class Grip { Start, End, Dot }

/**
 * When the dragged dot ticks, besides the touch itself: once on each arrival at a handle, not again
 * while it stays there. It starts as if at a handle, so a dot touched on one does not tick twice.
 */
internal class DotTicks {
    private var atHandle = true

    /** Whether the dot ticks on being dragged to [ms], kept inside [range]. */
    fun movedTo(ms: Float, range: ClosedFloatingPointRange<Float>): Boolean {
        val arrived = ms <= range.start || ms >= range.endInclusive
        val tick = arrived && !atHandle
        atHandle = arrived
        return tick
    }
}

/**
 * Which part of the trim bar a touch at [touchedMs] takes: the nearest of the two handles and
 * the playback [dotMs] (null when there is none). A handle wins a tie, so a dot parked on a
 * handle never stops that handle from being moved.
 */
internal fun gripAt(touchedMs: Float, range: ClosedFloatingPointRange<Float>, dotMs: Float?): Grip {
    val toStart = abs(touchedMs - range.start)
    val toEnd = abs(touchedMs - range.endInclusive)
    return when {
        dotMs != null && abs(touchedMs - dotMs) < min(toStart, toEnd) -> Grip.Dot
        toStart <= toEnd -> Grip.Start
        else -> Grip.End
    }
}

/** [range] with the [grip]ped handle moved to [ms], keeping at least [MIN_LENGTH_MS] between the two. */
internal fun moveHandle(
    grip: Grip,
    ms: Float,
    range: ClosedFloatingPointRange<Float>,
    duration: Float,
): ClosedFloatingPointRange<Float> = when (grip) {
    Grip.Start -> ms.coerceIn(0f, range.endInclusive - MIN_LENGTH_MS)..range.endInclusive
    Grip.End -> range.start..ms.coerceIn(range.start + MIN_LENGTH_MS, duration)
    Grip.Dot -> range
}

/**
 * A waveform over a bar with a start and an end handle and, while [dot] is given, a red dot at
 * the playback position. Lines down from the handles and the dot show where they fall in the sound,
 * and while playback is paused, or the dot is dragged, a flag on the dot's line shows its time.
 * The waveform is bright between the handles and faint where it will be cut away. While the dot
 * is dragged, the bars beside it glow red, most vividly the nearest, and lift as much as they are loud.
 * A touch takes whichever of the three is nearest (see [gripAt]) and drags it; a dragged dot
 * is silent while held and seeks where it is let go. A handle let go past the dot brings it along: the dot glides back
 * onto that handle and playback moves there. Two fingers zoom in and move along (see [TrimZoom]).
 */
@Composable
internal fun TrimBar(
    duration: Float,
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    /** Loudness slices, 0..1, spread evenly over the recording; null while not known. */
    peaks: FloatArray?,
    /** The same, [MAX_ZOOM] times finer, for a close look; null while not known. */
    finePeaks: FloatArray?,
    /** The playback position in ms; read while drawing, so its movement redraws only the bar. */
    dot: (() -> Float)?,
    /** Whether playback is running, so the dot glides along every frame. */
    playing: Boolean,
    /** The playback speed, 1 = normal: the dot glides at it. */
    speed: Float,
    /** Whether playback starts again at the start handle on reaching the end one. */
    looping: Boolean,
    /** Whether a flag on the dot's line shows its time; it also shows while the dot is dragged. */
    showTime: Boolean,
    onSeek: (Long) -> Unit,
    /** The dot is grabbed: playback goes quiet until [onSeek] on letting go. */
    onHold: () -> Unit,
) {
    val look = trimBarLook()
    val drag = remember { DotDrag() }
    val dragging by remember { derivedStateOf { drag.at != null } }
    val playhead = rememberPlayhead(dot, playing, dragging || drag.returning.isRunning, range, speed, looping)
    val shownDot: (() -> Float)? = dot?.let { { playhead.at(it) } }
    // Both read only while drawing, like the dot, so they fade without recomposing anything.
    val flag by animateFloatAsState(if (showTime || dragging) 1f else 0f, tween(TAG_FADE_MS), label = "flag")
    val still = reduceMotion()
    val ripple by animateRipple(dragging, still)
    val presence by animatePresence(dot != null, still)
    val reveal = rememberReveal(peaks)
    val zoom = remember(duration) { TrimZoom(duration) }
    val detail = remember(peaks, finePeaks) { peaks?.let { WaveDetail(it, finePeaks) } }
    val touch = rememberTouch(duration, zoom, range, shownDot, drag, still, onRangeChange, onSeek, onHold)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp + FlagSpace)
            .clipToBounds()
            .pointerInput(duration, block = touch),
    ) {
        val bar = barLayout(duration, zoom.view)
        detail?.let { drawWaveform(it.at(bar.zoom), bar, range, look, reveal.value, ripple, drag.rippleMs) }
        drawHandles(bar, range, look)
        if (presence > 0f) drawPlayhead(drag.shown(shownDot ?: { playhead.last }), bar, look, flag, presence)
    }
}

/**
 * What a touch on the trim bar does (see [dragGrips]): it moves the nearest handle or the dot, or, with two fingers,
 * zooms. The gesture outlives recompositions, so it reads the latest of everything given.
 */
@Composable
private fun rememberTouch(
    duration: Float,
    zoom: TrimZoom,
    range: ClosedFloatingPointRange<Float>,
    dot: (() -> Float)?,
    drag: DotDrag,
    still: Boolean,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onSeek: (Long) -> Unit,
    onHold: () -> Unit,
): suspend PointerInputScope.() -> Unit {
    val currentRange by rememberUpdatedState(range)
    val currentDot by rememberUpdatedState(dot)
    val currentOnRangeChange by rememberUpdatedState(onRangeChange)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnHold by rememberUpdatedState(onHold)
    val currentStill by rememberUpdatedState(still)
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    return remember<suspend PointerInputScope.() -> Unit>(duration, zoom) {
        {
            dragGrips(
                duration = duration,
                view = { zoom.view },
                range = { currentRange },
                dotMs = { currentDot?.invoke() },
                onRangeChange = { currentOnRangeChange(it) },
                onDotMove = { if (drag.moveTo(it)) currentOnHold() }, // Grabbed: silent until let go.
                onLetGo = { grip, kept ->
                    drag.letGo()?.let { currentOnSeek(it.toLong()) }
                    if (grip != Grip.Dot) {
                        val at = currentDot?.invoke()
                        scope.keepDotInside(at, kept, drag.returning, currentStill, currentOnSeek, tick)
                    }
                },
                // A second finger: the first one's move is put back, playback goes on from where it was.
                onUndo = { grip, before, dotBefore ->
                    if (grip == Grip.Dot) {
                        drag.letGo()
                        dotBefore?.let { currentOnSeek(it.toLong()) }
                    } else {
                        currentOnRangeChange(before)
                    }
                },
                onPinch = zoom::pinch,
                onPinchEnd = { zoom.settle(scope, currentStill, tick) },
                onSnap = tick,
            )
        }
    }
}

/** The playback dot while the bar is touched: dragged by the finger, or gliding back inside the handles. */
@Stable
private class DotDrag {
    /** Where the finger has dragged the dot, in ms; null while it is not dragged. */
    var at by mutableStateOf<Float?>(null)
        private set

    /** Where the ripple was last centred, so it can fade out in place after the finger lets go. */
    var rippleMs by mutableFloatStateOf(0f)
        private set

    /** Shown in place of the dot while it glides back inside the handles; playback is already there. */
    val returning = Animatable(0f)

    /** Drags the dot to [ms]; true if this grabbed it. */
    fun moveTo(ms: Float): Boolean {
        val grabbed = at == null
        at = ms
        rippleMs = ms
        return grabbed
    }

    /** The finger has let go: where the dot was dragged to, if it was. */
    fun letGo(): Float? = at.also { at = null }

    /** Where to draw the dot that is at [playback]: dragged, gliding back, or there. */
    fun shown(playback: () -> Float): Float = at ?: if (returning.isRunning) returning.value else playback()
}

/**
 * Where to draw the playback dot. While playing it runs on its own clock (see [SeekGlide], as the card's seek bar
 * does), since the phone reads the position unevenly and wrongly for a moment after a start (Serj: "dot jutters,
 * jumps back a little sometimes"). Paused, it stays where it stopped while the player rests near it. Once playback
 * closes, it stays where it was last drawn, to fade out there.
 */
@Stable
private class Playhead {
    /** Where the dot glides, or stopped gliding; null shows the player's own position. */
    private var glided by mutableStateOf<Float?>(null)

    /** Where the dot was last drawn, in ms. */
    var last = 0f
        private set

    fun at(dot: () -> Float): Float = (glided ?: dot()).also { last = it }

    /** The dot is moved by hand: once let go it starts afresh from the player, which is already there. */
    fun letGo() {
        glided = null
    }

    /**
     * Glides the dot with the clock until cancelled, between the handles of [range] if it [loops]; [dot] is the
     * player's position, null once closed.
     */
    suspend fun glide(
        dot: () -> Float?,
        range: () -> ClosedFloatingPointRange<Float>,
        speed: () -> Float,
        loops: () -> Boolean,
    ) {
        val player = dot() ?: return
        val glide = SeekGlide(glided?.takeIf { near(it, player) } ?: player)
        while (true) {
            withFrameMillis { frame ->
                val (from, end) = range().let { it.start to it.endInclusive }
                dot()?.let { glided = glide.at(frame, it, end, speed(), loops(), from) }
            }
        }
    }

    /** Keeps the paused dot where it stopped until the player is elsewhere (a seek) or closed. */
    suspend fun rest(dot: () -> Float?) {
        val stopped = glided ?: return
        snapshotFlow { dot()?.let { near(stopped, it) } ?: false }.first { !it }
        glided = null
    }
}

/**
 * The playback dot's [Playhead]: gliding at [speed] while [playing] and not [touched], never past the end handle of
 * [range], where playback stops, or, [looping], turns back to the start handle.
 */
@Composable
private fun rememberPlayhead(
    dot: (() -> Float)?,
    playing: Boolean,
    touched: Boolean,
    range: ClosedFloatingPointRange<Float>,
    speed: Float,
    looping: Boolean,
): Playhead {
    val playhead = remember { Playhead() }
    val currentDot by rememberUpdatedState(dot)
    val currentRange by rememberUpdatedState(range)
    val currentSpeed by rememberUpdatedState(speed)
    val currentLooping by rememberUpdatedState(looping)
    LaunchedEffect(playing, touched) {
        when {
            touched -> playhead.letGo()
            playing -> playhead.glide({ currentDot?.invoke() }, { currentRange }, { currentSpeed }, { currentLooping })
            else -> playhead.rest { currentDot?.invoke() }
        }
    }
    return playhead
}

/** A light tick as the dot is touched or lands on a handle; it follows the phone's touch feedback setting. */
@Composable
private fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
}

/** How strongly the bars around the dot are stirred: up quickly as a drag starts, fading slowly after. */
@Composable
private fun animateRipple(dragging: Boolean, still: Boolean): State<Float> = animateFloatAsState(
    if (dragging && !still) 1f else 0f,
    tween(if (dragging) RIPPLE_RISE_MS else RIPPLE_FADE_MS, easing = EaseOutSoft),
    label = "ripple",
)

/** How far the playback dot has faded in: in as playback opens, out as it closes; at once if [still]. */
@Composable
private fun animatePresence(present: Boolean, still: Boolean): State<Float> = animateFloatAsState(
    if (present) 1f else 0f,
    tween(if (still) 0 else DOT_FADE_MS),
    label = "dot",
)

/**
 * How far the waveform has grown in, 0..1, once [peaks] are known: it grows from the centre line,
 * sweeping left to right, rather than popping in when it is ready. Read only while drawing, so the
 * animation redraws the bar and nothing else.
 */
@Composable
private fun rememberReveal(peaks: FloatArray?): Animatable<Float, AnimationVector1D> {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(peaks) {
        if (peaks != null) reveal.animateTo(1f, tween(REVEAL_MS, easing = EaseOutSoft))
    }
    return reveal
}

/** The trim bar's colours and its flag's text, from the theme. */
private class TrimBarLook(
    val handle: Color,
    val track: Color,
    val dot: Color,
    val flagText: TextStyle,
    val measurer: TextMeasurer,
)

@Composable
private fun trimBarLook(): TrimBarLook {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    return TrimBarLook(
        handle = colors.onSurface,
        track = colors.surfaceContainerHighest,
        dot = colors.primary,
        flagText = SmallType.merge(Digits).copy(color = colors.onPrimary, fontWeight = FontWeight.SemiBold),
        measurer = measurer,
    )
}

/**
 * Lets a touch take whichever grip is nearest (see [gripAt]) and drag it. A handle reports each
 * move to [onRangeChange], the dot each place it is dragged to, inside the handles, to [onDotMove].
 * [onLetGo] learns which grip it was and where the handles ended up. A second finger turns the touch into a pinch:
 * [onUndo] puts back what the first one moved, then [onPinch] zooms and moves the [view] until the fingers lift.
 */
private suspend fun PointerInputScope.dragGrips(
    duration: Float,
    view: () -> TrimView,
    range: () -> ClosedFloatingPointRange<Float>,
    dotMs: () -> Float?,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onDotMove: (Float) -> Unit,
    onLetGo: (Grip, ClosedFloatingPointRange<Float>) -> Unit,
    onUndo: (Grip, ClosedFloatingPointRange<Float>, Float?) -> Unit,
    /** Where the fingers' middle was (ms), how much they spread, how far they moved the view (ms). */
    onPinch: (Float, Float, Float) -> Unit,
    onPinchEnd: () -> Unit,
    /** The dot has been touched or has reached a handle; moving a handle never ticks. */
    onSnap: () -> Unit,
) {
    val inset = HandleRadius.toPx()
    fun msAt(x: Float) = view().msAt((x - inset) / (size.width - 2 * inset), duration)
    awaitEachGesture {
        val down = awaitFirstDown()
        val touched = msAt(down.position.x)
        val before = range()
        val dotBefore = dotMs()
        val grip = gripAt(touched, before, dotBefore)
        // Kept here too, as the window may not have caught up with the last move yet.
        var latest = before
        val ticks = DotTicks()
        if (grip == Grip.Dot) onSnap()
        fun moveTo(ms: Float) {
            if (grip == Grip.Dot) {
                val at = ms.coerceIn(latest.start, latest.endInclusive)
                onDotMove(at)
                if (ticks.movedTo(at, latest)) onSnap()
            } else {
                latest = moveHandle(grip, ms, latest, duration)
                onRangeChange(latest)
            }
        }
        moveTo(touched)
        down.consume()
        if (followOne(down.id) { moveTo(msAt(it.position.x)) }) {
            onLetGo(grip, latest)
        } else {
            onUndo(grip, before, dotBefore)
            pinch(size.width - 2 * inset, view, ::msAt, onPinch)
            onPinchEnd()
        }
    }
}

/** Follows the finger [id] with [onMove] until it lifts (true), or until a second finger comes down (false). */
private suspend fun AwaitPointerEventScope.followOne(id: PointerId, onMove: (PointerInputChange) -> Unit): Boolean {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) return false
        val change = event.changes.firstOrNull { it.id == id } ?: return true
        if (!change.pressed) return true
        if (change.positionChanged()) {
            onMove(change)
            change.consume()
        }
    }
}

/** Two fingers zoom about their middle and move the [view] with [onPinch], until every finger lifts. */
private suspend fun AwaitPointerEventScope.pinch(
    width: Float,
    view: () -> TrimView,
    msAt: (Float) -> Float,
    onPinch: (Float, Float, Float) -> Unit,
) {
    do {
        val event = awaitPointerEvent()
        val middle = event.calculateCentroid(useCurrent = false)
        if (middle.isSpecified) {
            onPinch(msAt(middle.x), event.calculateZoom(), event.calculatePan().x / width * view().span)
        }
        event.changes.forEach { if (it.positionChanged()) it.consume() }
    } while (event.changes.any { it.pressed })
}

/**
 * Moves playback onto the nearer handle if a handle was let go past the dot at [at], and lets the
 * dot glide there in [returning]. Started at once, so no frame shows the dot already in its new place.
 */
private fun CoroutineScope.keepDotInside(
    at: Float?,
    kept: ClosedFloatingPointRange<Float>,
    returning: Animatable<Float, AnimationVector1D>,
    still: Boolean,
    onSeek: (Long) -> Unit,
    onLanded: () -> Unit,
) {
    if (at == null) return
    val inside = at.coerceIn(kept.start, kept.endInclusive)
    if (inside == at) return
    onSeek(inside.toLong())
    if (still) {
        onLanded()
        return
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
        returning.snapTo(at)
        returning.animateTo(inside, tween(RETURN_MS, easing = EaseOutSoft))
        onLanded()
    }
}

/** Where things fall on the trim bar, in pixels. */
private class BarLayout(
    val inset: Float,
    val width: Float,
    val trackY: Float,
    val waveTop: Float,
    val waveHeight: Float,
    val duration: Float,
    /** The part of the recording in view: all of it, or less, zoomed in. */
    val view: TrimView,
) {
    val waveMiddle = waveTop + waveHeight / 2
    val zoom = view.zoom(duration)

    fun x(ms: Float) = inset + (ms - view.start) / view.span * width

    fun at(ms: Float) = Offset(x(ms), trackY)
}

private fun DrawScope.barLayout(duration: Float, view: TrimView): BarLayout {
    val inset = HandleRadius.toPx()
    val trackY = size.height - inset
    val waveTop = FlagSpace.toPx()
    return BarLayout(
        inset = inset,
        width = size.width - 2 * inset,
        trackY = trackY,
        waveTop = waveTop,
        waveHeight = trackY - waveTop - inset - 8.dp.toPx(),
        duration = duration,
        view = view,
    )
}

/**
 * The waveform, grown in as far as [shown] (0..1). Bright between the handles, faint where it will be
 * cut away; around [rippleMs], as strongly as [stir] (0..1), the bars glow red and lift.
 */
private fun DrawScope.drawWaveform(
    slices: FloatArray,
    bar: BarLayout,
    range: ClosedFloatingPointRange<Float>,
    look: TrimBarLook,
    shown: Float,
    stir: Float,
    rippleMs: Float,
) {
    val barWidth = bar.width * bar.zoom / slices.size * 0.6f
    val minBar = 2.dp.toPx()
    val rippleX = bar.x(rippleMs)
    val liftReach = LiftReach.toPx()
    val glowReach = GlowReach.toPx()

    // 1 right at the dragged dot, fading to about a third at [reach] either side.
    fun nearness(dx: Float, reach: Float): Float {
        val d = dx / reach
        return exp(-d * d) * stir
    }

    val tallest = bar.waveHeight / 2 + 5.dp.toPx()
    // Only the slices in view, and one beyond either side.
    val first = (bar.view.start / bar.duration * slices.size).toInt() - 1
    val last = ((bar.view.start + bar.view.span) / bar.duration * slices.size).toInt() + 1
    for (i in first.coerceAtLeast(0)..last.coerceAtMost(slices.lastIndex)) {
        val peak = slices[i]
        val grow = ((shown - REVEAL_SWEEP * i / slices.size) / (1 - REVEAL_SWEEP)).coerceIn(0f, 1f)
        if (grow == 0f) continue
        val ms = (i + 0.5f) / slices.size * bar.duration
        // Around the dragged dot the nearest bars glow reddest, and loud bars lift where quiet ones
        // barely move. The cut-away part stays still.
        val stirred = stir > 0f && ms in range
        val dx = bar.x(ms) - rippleX
        val lift = if (stirred) RIPPLE_LIFT * nearness(dx, liftReach) * peak else 0f
        val half = min(max(peak * bar.waveHeight, minBar) / 2 * grow * (1 + lift), tallest)
        val base = look.handle.copy(alpha = (if (ms in range) 0.75f else 0.2f) * grow)
        val loudness = 1 - GLOW_LOUDNESS + GLOW_LOUDNESS * peak
        val glow = if (stirred) GLOW_STRENGTH * nearness(dx, glowReach) * loudness else 0f
        val color = if (glow > 0f) lerp(base, look.dot, glow) else base
        val top = Offset(bar.x(ms), bar.waveMiddle - half)
        val bottom = Offset(bar.x(ms), bar.waveMiddle + half)
        drawLine(color, top, bottom, barWidth, StrokeCap.Round)
    }
}

/** The track, the kept part over it, and the two handles with their lines up through the waveform. */
private fun DrawScope.drawHandles(bar: BarLayout, range: ClosedFloatingPointRange<Float>, look: TrimBarLook) {
    val marker = 1.5.dp.toPx()
    fun mark(ms: Float) = drawLine(look.handle, Offset(bar.x(ms), bar.waveTop), bar.at(ms), marker)
    mark(range.start)
    mark(range.endInclusive)

    val stroke = TrackHeight.toPx()
    drawLine(look.track, bar.at(0f), bar.at(bar.duration), stroke, StrokeCap.Round)
    drawLine(look.handle, bar.at(range.start), bar.at(range.endInclusive), stroke, StrokeCap.Round)
    drawCircle(look.handle, HandleRadius.toPx(), bar.at(range.start))
    drawCircle(look.handle, HandleRadius.toPx(), bar.at(range.endInclusive))
}

/**
 * The playback dot at [ms] with its line, as far as [shown] (0..1) has faded in, and, as far as [flag]
 * (0..1) has too, the flag with its time.
 */
private fun DrawScope.drawPlayhead(ms: Float, bar: BarLayout, look: TrimBarLook, flag: Float, shown: Float) {
    val x = bar.x(ms)
    // Zoomed in, the dot may be out of view, and its flag with it.
    if (x < -DotRadius.toPx() || x > size.width + DotRadius.toPx()) return
    val dot = look.dot.copy(alpha = shown)
    drawLine(dot, Offset(x, bar.waveTop), bar.at(ms), PlayheadWidth.toPx(), StrokeCap.Round)
    drawCircle(dot, DotRadius.toPx(), bar.at(ms))
    val tag = flag * shown
    if (tag <= 0f) return
    // A rounded tag above the line, kept inside the bar at either end.
    val text = look.measurer.measure(formatClock(ms.toLong()), look.flagText)
    val height = FlagHeight.toPx()
    val padding = FlagPadding.toPx()
    val flagWidth = text.size.width + 2 * padding
    val left = (x - flagWidth / 2).coerceIn(0f, size.width - flagWidth)
    val color = look.dot.copy(alpha = tag)
    drawLine(color, Offset(x, height), Offset(x, bar.waveTop), PlayheadWidth.toPx())
    drawRoundRect(color, Offset(left, 0f), Size(flagWidth, height), CornerRadius(height / 2))
    drawText(text, topLeft = Offset(left + padding, (height - text.size.height) / 2), alpha = tag)
}
