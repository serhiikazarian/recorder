package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.EmptyEdges
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * How many times the empty ends fade in from clear to dim red, both at once, as the window finds them; they stay on the
 * last until their handle moves (Serj: "go from transperent to dim three times slowly and then stop on dim"; 5.19:
 * "make flashing happen twice").
 */
private const val FADES = 2

/**
 * Each fade in or out, in ms: slow and gradual (Serj: at 700 they seemed to "jitter or struggle"; at 1000 "make this
 * flashing smoother, more gradual and gentle"; once smooth, "a little faster it feels a bit drawn out").
 */
private const val FADE_MS = 1_100

/** A snapped end's glow: this many times its dim red... */
private const val GLOW = 1.5f

/** ...up this fast, in ms... */
private const val GLOW_UP_MS = 200

/** ...and down this slowly. */
private const val GLOW_DOWN_MS = 450

/** How near its empty end, on screen, a dragged handle snaps onto it. */
internal val SnapReach = 12.dp

/** Where the empty end that [grip]'s handle cuts away meets the sound, in ms; null when that end is not empty. */
internal fun EmptyEdges.edgeOf(grip: Grip, duration: Float): Float? = when (grip) {
    Grip.Start -> leadMs.takeIf { it > 0 }?.toFloat()
    Grip.End -> tailMs.takeIf { it > 0 }?.let { duration - it }
    Grip.Dot -> null
}

/** Where [grip]'s handle sits in [range]: its start or its end. */
internal fun heldBy(grip: Grip, range: ClosedFloatingPointRange<Float>) =
    if (grip == Grip.Start) range.start else range.endInclusive

/** Whether [grip]'s handle sits on its empty end in [range] of [duration]. */
internal fun EmptyEdges.holds(grip: Grip, range: ClosedFloatingPointRange<Float>, duration: Float) =
    edgeOf(grip, duration) == heldBy(grip, range)

/**
 * Those of these empty ends that their handles in [range] of [duration] have not reached yet; null when none is left.
 * An end found only after its handle was moved onto or past it is cut away already, so it is not marked (Serj saw its
 * red as a "phantom line" far behind the handle).
 */
internal fun EmptyEdges.notReached(range: ClosedFloatingPointRange<Float>, duration: Float): EmptyEdges? {
    val lead = leadMs.takeIf { range.start < it } ?: 0L
    val tail = tailMs.takeIf { range.endInclusive > duration - it } ?: 0L
    return if (lead == leadMs && tail == tailMs) this else EmptyEdges(lead, tail).takeIf { lead > 0 || tail > 0 }
}

/**
 * What the bar shows once a handle is let go on its empty end, kept [range] of [duration]: from a start handle on its
 * end to an end handle on its end, the recording's own ends where a handle is not, so the end not yet dealt with stays
 * in view (Serj: "the right part should stay in the view and also highlighted until I deal with it too").
 */
internal fun EmptyEdges.framed(range: ClosedFloatingPointRange<Float>, duration: Float): TrimView = framedView(
    fromMs = if (holds(Grip.Start, range, duration)) range.start else 0f,
    toMs = if (holds(Grip.End, range, duration)) range.endInclusive else duration,
    duration = duration,
)

/**
 * The help with the empty ends (snap, tick, glow, zoom in) until a handle has been let go on each of them; then it
 * stays out of the way until Trim opens again (Serj: "not to intervene anymore until next opening").
 */
internal class EdgeHelp(private val duration: Float) {
    private val settled = mutableSetOf<Grip>()

    /** [edges] while one of them is still to be dealt with; null once each has been. */
    fun helping(edges: EmptyEdges?): EmptyEdges? =
        edges?.takeIf { e -> listOf(Grip.Start, Grip.End).any { e.edgeOf(it, duration) != null && it !in settled } }

    /**
     * Where the bar zooms in to ([framed]) if [grip]'s handle was let go on its empty end of [edges] in [range], which
     * then counts as dealt with; null if not, or once each end has been.
     */
    fun letGo(edges: EmptyEdges?, grip: Grip, range: ClosedFloatingPointRange<Float>): TrimView? =
        helping(edges)?.takeIf { it.holds(grip, range, duration) }?.let {
            settled += grip
            it.framed(range, duration)
        }
}

/**
 * Pulls a dragged handle onto its empty end, like a detent: within reach it sits right on it. [on] says whether the
 * handle was already there when grabbed, so touching it there does not count as landing.
 */
internal class EdgeSnap(private var on: Boolean) {
    /** Whether the last [pull] brought the handle onto its end from off it: the moment to tick and glow. */
    var landed = false
        private set

    /** Where a handle dragged to [ms] goes: onto [edge] when within [reachMs] of it, otherwise where dragged. */
    fun pull(ms: Float, edge: Float?, reachMs: Float): Float {
        val near = edge?.takeIf { abs(ms - it) <= reachMs }
        landed = near != null && !on
        on = near != null
        return near ?: ms
    }
}

/**
 * How red each empty end is, 1 its dim red: both fade in [FADES] times when found ([rememberEdgeFlash]), on one clock so
 * they keep in step (Serj: they flashed "out of sync"), and stay on the last, even while a handle is dragged, until a
 * handle snaps onto its end ([land]): that end glows once and its red goes (Serj: "make it stay until ползунок snapped,
 * keep flash"). With motion reduced ([still]) they show dim red at once and go at once, and never glow.
 */
@Stable
internal class EdgeFlash(private val scope: CoroutineScope, private val still: Boolean) {
    /** Both ends' red. */
    private val red = Animatable(0f)

    /** How much of [red] each end still shows: all of it until its handle snaps onto it. */
    private val leadLeft = Animatable(1f)
    private val tailLeft = Animatable(1f)
    private val glow = Animatable(0f)
    private var glowing by mutableStateOf<Grip?>(null)

    private fun left(grip: Grip) = if (grip == Grip.Start) leadLeft else tailLeft

    /** How red the end [grip]'s handle cuts away is, 1 its dim red. Read while drawing, so it redraws only the bar. */
    fun at(grip: Grip): Float = max(red.value * left(grip).value, if (glowing == grip) glow.value else 0f)

    /** Both ends fade in together. */
    fun flash() {
        scope.launch { if (still) red.snapTo(1f) else red.fadeIn() }
    }

    /** [grip]'s handle has just snapped onto its empty end: that end glows once as its red goes. */
    fun land(grip: Grip) {
        val left = left(grip)
        scope.launch { if (still) left.snapTo(0f) else left.animateTo(0f, tween(FADE_MS, easing = EaseBreath)) }
        if (still) return
        glowing = grip
        scope.launch {
            glow.animateTo(GLOW, tween(GLOW_UP_MS, easing = EaseInOutSoft))
            glow.animateTo(0f, tween(GLOW_DOWN_MS, easing = EaseInOutSoft))
        }
    }
}

/** An [EdgeFlash] that fades in the empty ends once [edges] are found. */
@Composable
internal fun rememberEdgeFlash(edges: EmptyEdges?, still: Boolean): EdgeFlash {
    val scope = rememberCoroutineScope()
    val flash = remember(still) { EdgeFlash(scope, still) }
    LaunchedEffect(edges, flash) { if (edges != null) flash.flash() }
    return flash
}

/** From clear to dim red [FADES] times, smoothly, back to clear between, resting on dim. */
private suspend fun Animatable<Float, AnimationVector1D>.fadeIn() {
    repeat(FADES) {
        if (it > 0) animateTo(0f, tween(FADE_MS, easing = EaseBreath))
        animateTo(1f, tween(FADE_MS, easing = EaseBreath))
    }
}
