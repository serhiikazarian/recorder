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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How many times the empty ends flash red as the window finds them (Serj's pick: twice). */
private const val FLASHES = 2

/** Each flash, and a snapped end's glow: up this fast, in ms... */
private const val FLASH_UP_MS = 220

/** ...and down this slowly. */
private const val FLASH_DOWN_MS = 420

/** With motion reduced, the empty ends show red this long, still, in place of the flashes. */
private const val STILL_SHOW_MS = 1_200L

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
 * How red each empty end is: both flash [FLASHES] times once found ([rememberEdgeFlash]), and the one a handle snaps
 * onto glows once more ([land]). With motion reduced ([still]) they show still for a moment instead, and never glow.
 */
@Stable
internal class EdgeFlash(private val scope: CoroutineScope, private val still: Boolean) {
    private val flash = Animatable(0f)
    private val glow = Animatable(0f)
    private var glowing by mutableStateOf<Grip?>(null)

    /** How red the end [grip]'s handle cuts away is, 0..1. Read while drawing, so it redraws only the bar. */
    fun at(grip: Grip): Float = max(flash.value, if (glowing == grip) glow.value else 0f)

    suspend fun flash() {
        if (still) {
            flash.snapTo(1f)
            delay(STILL_SHOW_MS)
            flash.snapTo(0f)
        } else {
            repeat(FLASHES) { flash.pulse() }
        }
    }

    /** [grip]'s handle has just snapped onto its empty end: that end glows once. */
    fun land(grip: Grip) {
        if (still) return
        glowing = grip
        scope.launch { glow.pulse() }
    }
}

/** An [EdgeFlash] that flashes the empty ends once [edges] are found. */
@Composable
internal fun rememberEdgeFlash(edges: EmptyEdges?, still: Boolean): EdgeFlash {
    val scope = rememberCoroutineScope()
    val flash = remember(still) { EdgeFlash(scope, still) }
    LaunchedEffect(edges, flash) { if (edges != null) flash.flash() }
    return flash
}

private suspend fun Animatable<Float, AnimationVector1D>.pulse() {
    animateTo(1f, tween(FLASH_UP_MS, easing = EaseOutSoft))
    animateTo(0f, tween(FLASH_DOWN_MS, easing = EaseOutSoft))
}
