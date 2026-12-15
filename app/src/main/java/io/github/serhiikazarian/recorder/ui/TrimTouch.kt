package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.serhiikazarian.recorder.EmptyEdges
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** How long the playback dot takes to glide back onto a handle that was moved past it. */
private const val RETURN_MS = 280

/**
 * How far ahead of the finger a dragged grip is drawn, in ms of its movement: about the time the phone takes to show a
 * touch, so a fast handle stays under the finger instead of trailing it (Serj).
 */
private const val LEAD_MS = 24f

/** A finger that sends no move for this long has stopped: the grip is drawn right at it again. */
private const val STILL_MS = 40L

/** How much each new touch counts in the finger's speed; the rest is the speed so far, so one uneven touch can't jolt. */
private const val LEAD_SMOOTHING = 0.5f

internal enum class Grip { Start, End, Dot }

/** Where a dragged finger will be by the time the screen shows it: ahead of its last touch by its speed ([LEAD_MS]). */
internal class TouchLead {
    private var lastX = 0f
    private var lastMs: Long? = null
    private var speed = 0f // px per ms

    /** Where to draw a grip whose finger is at [x] at [ms]. */
    fun ahead(x: Float, ms: Long): Float {
        val since = lastMs?.let { ms - it }
        if (since == null || since > 0) {
            if (since != null) speed += LEAD_SMOOTHING * ((x - lastX) / since - speed)
            lastX = x
            lastMs = ms
        }
        return x + speed * LEAD_MS
    }

    /** The finger has stopped: no lead until it moves again. Whether there was one. */
    fun still(): Boolean = (speed != 0f).also { speed = 0f }
}

/**
 * When something dragged ticks: once on each arrival at an end of its range, not again while it stays there. The
 * dot's ends are the handles; a handle's are the recording's start and end (Serj). It starts as if at an end, so a
 * dot touched on a handle does not tick twice, nor does a handle touched at the recording's end.
 */
internal class EndTicks {
    private var atEnd = true

    /** Whether it ticks on being dragged to [ms], kept inside [range]. */
    fun movedTo(ms: Float, range: ClosedFloatingPointRange<Float>): Boolean {
        val arrived = ms <= range.start || ms >= range.endInclusive
        val tick = arrived && !atEnd
        atEnd = arrived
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

/**
 * Whether a touch at [touchedMs] lands on both handles at once, each within [reachMs] of it: on a very short part they
 * overlap, and which one moves is then up to the way the finger first goes (Serj: it grabbed the one that was stuck).
 */
internal fun onBothHandles(touchedMs: Float, range: ClosedFloatingPointRange<Float>, reachMs: Float) =
    abs(touchedMs - range.start) <= reachMs && abs(touchedMs - range.endInclusive) <= reachMs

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
 * What a touch on the trim bar does (see [dragGrips]): it moves the nearest handle or the dot, or, with two fingers,
 * zooms. A handle snaps onto its empty end in [edges], with a tick, and tells [onLand], until each end has been let go on
 * ([EdgeHelp]). The gesture outlives
 * recompositions, so it reads the latest of everything given.
 */
@Composable
internal fun rememberTouch(
    duration: Float,
    zoom: TrimZoom,
    range: ClosedFloatingPointRange<Float>,
    dot: (() -> Float)?,
    drag: DotDrag,
    still: Boolean,
    edges: EmptyEdges?,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onSeek: (Long) -> Unit,
    onHold: () -> Unit,
    onLand: (Grip) -> Unit,
): suspend PointerInputScope.() -> Unit {
    val currentRange by rememberUpdatedState(range)
    val currentEdges by rememberUpdatedState(edges)
    val help = remember(duration) { EdgeHelp(duration) }
    val currentOnLand by rememberUpdatedState(onLand)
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
                    // Let go on its empty end, the bar zooms in onto what is left to trim (Serj).
                    help.letGo(currentEdges, grip, kept)?.let { zoom.frame(scope, it, currentStill) }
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
                onPush = { grip, follow ->
                    zoom.widen(scope, toStart = grip == Grip.Start, still = currentStill, onStep = follow)
                },
                onPinch = zoom::pinch,
                onPinchEnd = { zoom.settle(scope, currentStill, tick) },
                onSnap = tick,
                edgeOf = { help.helping(currentEdges)?.edgeOf(it, duration) },
                onLand = {
                    tick()
                    currentOnLand(it)
                },
            )
        }
    }
}

/** The playback dot while the bar is touched: dragged by the finger, or gliding back inside the handles. */
@Stable
internal class DotDrag {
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

/** A light tick as the dot is touched or lands on a handle; it follows the phone's touch feedback setting. */
@Composable
private fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
}

/**
 * One drag of [grip]'s handle over a recording [duration] long, the handles at [from] when it starts: it snaps onto its
 * empty end at [edge] ([EdgeSnap]) and ticks on reaching the recording's start or end ([EndTicks]).
 */
internal class HandleDrag(
    private val grip: Grip,
    from: ClosedFloatingPointRange<Float>,
    private val edge: Float?,
    private val duration: Float,
) {
    /** Where the handles are; kept here, as the window may not have caught up with the last move yet. */
    var range = from
        private set
    private val snap = EdgeSnap(on = edge == heldBy(grip, from))
    private val ticks = EndTicks()

    /** Whether the last move snapped the handle onto its empty end: the moment to tick and glow. */
    val landed get() = snap.landed

    /**
     * Moves the handle for a finger at [ms]: drawn at [aheadMs], where the finger will be once the screen shows it,
     * unless it snaps onto its end within [reachMs]. Where the finger itself is decides the snap and the ticks, so they
     * never come early. Whether it reached the recording's start or end.
     */
    fun moveTo(ms: Float, aheadMs: Float, reachMs: Float): Boolean {
        val pulled = snap.pull(ms, edge, reachMs)
        val reached = heldBy(grip, moveHandle(grip, pulled, range, duration))
        range = moveHandle(grip, if (pulled == ms) aheadMs else pulled, range, duration)
        return ticks.movedTo(reached, 0f..duration)
    }
}

/**
 * Lets a touch take whichever grip is nearest (see [gripAt]) and drag it. A handle reports each
 * move to [onRangeChange], snapping onto its empty end ([edgeOf], [EdgeSnap]) within [SnapReach] of it, and the dot
 * each place it is dragged to, inside the handles, to [onDotMove].
 * A handle pushed against the bar's side tells [onPush], which keeps it under the finger as the view moves ([follow]).
 * The dot ticks on reaching a handle, a handle on reaching the recording's start or end ([EndTicks], [onSnap]).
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
    onPush: (Grip, follow: () -> Unit) -> Unit,
    /** Where the fingers' middle was (ms), how much they spread, how far they moved the view (ms). */
    onPinch: (Float, Float, Float) -> Unit,
    onPinchEnd: () -> Unit,
    /** The dot has been touched or has reached a handle, or a handle the recording's start or end. */
    onSnap: () -> Unit,
    /** Where the empty end that a handle cuts away meets the sound; null for none. */
    edgeOf: (Grip) -> Float?,
    /** A handle has just snapped onto its empty end. */
    onLand: (Grip) -> Unit,
) {
    val inset = HandleRadius.toPx()
    fun msAt(x: Float) = view().msAt((x - inset) / (size.width - 2 * inset), duration)
    fun msAcross(px: Float) = px / (size.width - 2 * inset) * view().span
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val touched = msAt(down.position.x)
        val before = range()
        val dotBefore = dotMs()
        val grip = takeGrip(down, touched, before, dotBefore, msAcross(HandleRadius.toPx())) ?: return@awaitEachGesture
        val handle = HandleDrag(grip, before, edgeOf(grip), duration)
        val ticks = EndTicks()
        if (grip == Grip.Dot) onSnap()
        // The finger at [x] across, to be shown at [aheadX] (see [TouchLead]).
        fun moveTo(x: Float, aheadX: Float = x) {
            val ms = msAt(x)
            val latest = handle.range
            if (grip == Grip.Dot) {
                val at = ms.coerceIn(latest.start, latest.endInclusive)
                onDotMove(at)
                if (ticks.movedTo(at, latest)) onSnap()
            } else {
                val ticked = handle.moveTo(ms, msAt(aheadX), msAcross(SnapReach.toPx()))
                onRangeChange(handle.range)
                when {
                    handle.landed -> onLand(grip)
                    ticked -> onSnap()
                }
            }
        }

        // At the bar's side, the handle can go no further on screen.
        fun pushes(x: Float) = (grip == Grip.Start && x <= inset) || (grip == Grip.End && x >= size.width - inset)

        // Picked by its first move, the handle starts where the finger is now; a second finger meanwhile: a pinch.
        val pinching = currentEvent.changes.count { it.pressed } > 1
        if (!pinching) moveTo((currentEvent.changes.firstOrNull { it.id == down.id } ?: down).position.x)
        val moved = !pinching && followHeld(down.id, ::pushes, { onPush(grip, it) }, ::moveTo)
        if (moved) {
            onLetGo(grip, handle.range)
        } else {
            onUndo(grip, before, dotBefore)
            pinch(size.width - 2 * inset, view, ::msAt, onPinch)
            onPinchEnd()
        }
    }
}

/**
 * What the finger [down] at [touchedMs] takes: the nearest grip ([gripAt]), or, on both handles at once
 * ([onBothHandles], within [reachMs]), the handle on the side it first moves to past the touch slop: [Grip.Start] to
 * the left, [Grip.End] to the right. Null if it lifts first; a second finger takes [Grip.Start], moving nothing.
 */
private suspend fun AwaitPointerEventScope.takeGrip(
    down: PointerInputChange,
    touchedMs: Float,
    range: ClosedFloatingPointRange<Float>,
    dotMs: Float?,
    reachMs: Float,
): Grip? {
    if (!onBothHandles(touchedMs, range, reachMs)) return gripAt(touchedMs, range, dotMs)
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) return Grip.Start
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed) return null
        if (change.positionChanged()) change.consume()
        val dx = change.position.x - down.position.x
        if (abs(dx) > viewConfiguration.touchSlop) return if (dx < 0) Grip.Start else Grip.End
    }
}

/**
 * Follows the finger [id] with [moveTo] (where it is across) as [followOne] does, a little ahead of it while it moves
 * ([TouchLead]) and right where it lifts. Pushed against the bar's side ([pushes]), [onPush] gets a follow-up that
 * keeps the grip under the finger while the view glides beneath it, not at the time it last touched, until it lifts.
 */
private suspend fun AwaitPointerEventScope.followHeld(
    id: PointerId,
    pushes: (Float) -> Boolean,
    onPush: (follow: () -> Unit) -> Unit,
    moveTo: (x: Float, aheadX: Float) -> Unit,
): Boolean {
    var x: Float? = null
    val lead = TouchLead()
    // Right at the finger: as the view glides, once it stops, and where it lifts.
    val atFinger: () -> Unit = { x?.let { moveTo(it, it) } }
    try {
        return followOne(id, { if (lead.still()) atFinger() }) {
            val at = it.position.x
            x = at
            moveTo(at, lead.ahead(at, it.uptimeMillis))
            if (pushes(at)) onPush(atFinger)
        }.also { lifted -> if (lifted) atFinger() }
    } finally {
        x = null // Lifted, or the touch cut short: the glide moves the grip no more.
    }
}

/**
 * Follows the finger [id] with [onMove], and [onStill] each time it sends nothing for [STILL_MS], until it lifts
 * (true), or until a second finger comes down (false).
 */
private suspend fun AwaitPointerEventScope.followOne(
    id: PointerId,
    onStill: () -> Unit,
    onMove: (PointerInputChange) -> Unit,
): Boolean {
    while (true) {
        val event = withTimeoutOrNull(STILL_MS) { awaitPointerEvent() }
        if (event == null) {
            onStill()
            continue
        }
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
