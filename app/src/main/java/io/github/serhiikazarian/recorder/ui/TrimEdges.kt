package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
 * last until their handle moves (Serj: "go from transperent to dim three times slowly and then stop on dim").
 */
private const val FADES = 3

/** Each fade in or out, in ms: slow. */
private const val FADE_MS = 700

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
 * How red each empty end is, 1 its dim red: both fade in [FADES] times at once when found ([rememberEdgeFlash]) and
 * stay on the last until that end's handle moves ([clear]); the one a handle snaps onto glows once ([land]). With
 * motion reduced ([still]) they show dim red at once and go at once, and never glow.
 */
@Stable
internal class EdgeFlash(private val scope: CoroutineScope, private val still: Boolean) {
    private val lead = Animatable(0f)
    private val tail = Animatable(0f)
    private val glow = Animatable(0f)
    private var glowing by mutableStateOf<Grip?>(null)

    /** Ends whose handle has moved: their red is gone for good. */
    private val cleared = HashSet<Grip>()

    private fun light(grip: Grip) = if (grip == Grip.Start) lead else tail

    /** How red the end [grip]'s handle cuts away is, 1 its dim red. Read while drawing, so it redraws only the bar. */
    fun at(grip: Grip): Float = max(light(grip).value, if (glowing == grip) glow.value else 0f)

    /** Both ends fade in together, each on its own, so moving one handle meanwhile stops only its end. */
    fun flash() {
        for (grip in listOf(Grip.Start, Grip.End)) {
            if (grip in cleared) continue
            scope.launch {
                val light = light(grip)
                if (still) light.snapTo(1f) else light.fadeIn()
            }
        }
    }

    /** [grip]'s handle has moved: its end's red fades, and never comes back. */
    fun clear(grip: Grip) {
        if (!cleared.add(grip)) return
        val light = light(grip)
        scope.launch {
            if (still) light.snapTo(0f) else light.animateTo(0f, tween(FADE_MS, easing = EaseInOutSoft))
        }
    }

    /** [grip]'s handle has just snapped onto its empty end: that end glows once. */
    fun land(grip: Grip) {
        if (still) return
        glowing = grip
        scope.launch {
            glow.animateTo(GLOW, tween(GLOW_UP_MS, easing = EaseInOutSoft))
            glow.animateTo(0f, tween(GLOW_DOWN_MS, easing = EaseInOutSoft))
        }
    }
}

/**
 * An [EdgeFlash] that fades in the empty ends once [edges] are found; an end's red goes once its handle has left the
 * end of the recording, kept [range] of [duration].
 */
@Composable
internal fun rememberEdgeFlash(
    edges: EmptyEdges?,
    still: Boolean,
    range: ClosedFloatingPointRange<Float>,
    duration: Float,
): EdgeFlash {
    val scope = rememberCoroutineScope()
    val flash = remember(still) { EdgeFlash(scope, still) }
    SideEffect {
        if (range.start > 0f) flash.clear(Grip.Start)
        if (range.endInclusive < duration) flash.clear(Grip.End)
    }
    LaunchedEffect(edges, flash) { if (edges != null) flash.flash() }
    return flash
}

/** From clear to dim red [FADES] times, smoothly, back to clear between, resting on dim. */
private suspend fun Animatable<Float, AnimationVector1D>.fadeIn() {
    repeat(FADES) {
        if (it > 0) animateTo(0f, tween(FADE_MS, easing = EaseInOutSoft))
        animateTo(1f, tween(FADE_MS, easing = EaseInOutSoft))
    }
}
