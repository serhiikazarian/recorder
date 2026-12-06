package io.github.serhiikazarian.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.backingShare
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** How high the orange's waves rise and fall about its level. */
private val WaveHeight = 2.5.dp

/** How quickly the first swell drifts across, in radians a second. */
private const val SWELL_FAST = 2.4f

/** How quickly the second swell drifts back the other way: out of step with the first, so it never repeats evenly. */
private const val SWELL_SLOW = 1.5f

/** How many of the second swell's waves fit across the disc for each of the first's. */
private const val SWELL_SPAN = 1.7f

/** The second wave, behind the first and out of step with it, shows this much of the orange (1 = all). */
private const val BACK_WAVE_ALPHA = 0.45f

/** Within this share of the disc from its bottom or top the waves calm down, so it starts and ends flat. */
private const val CALM_EDGE = 0.12f

/** How far apart the points that draw the surface are, in pixels. */
private const val SURFACE_STEP_PX = 3f

/** A splash may come once in each such stretch, at an uneven moment within it. */
private const val SPLASH_EVERY_MS = 3_400L

/** How long a splash's drops are in the air. */
private const val SPLASH_MS = 650L

/** The share of stretches that pass with no splash, so splashes come unevenly. */
private const val SPLASH_SKIP = 0.35f

/** How high a splash's drops leap above the surface. */
private val SplashHeight = 7.dp

/** How far each of a splash's two drops flies to its side. */
private val SplashSpread = 4.dp

/** How big a splash's drops are, across. */
private val DropSize = 3.dp

/**
 * The orange that rises in an overdub's mic disc as its backing plays: how full it is ([level], 0..1) and the
 * clock its waves move by. It keeps its last level once the overdub ends, while it fades away.
 */
internal class BackingFill(level: Float) {
    var level by mutableFloatStateOf(level)
    var clockMs by mutableLongStateOf(0L)
    val surface = Path()
}

/**
 * The orange of a disc whose recording, [lengthMs] long, is the backing of an overdub while [overdub] gives the
 * take's captured time. It moves with every frame, and only while in view.
 */
@Composable
internal fun rememberBackingFill(overdub: (() -> Long)?, lengthMs: Long, loop: Boolean): BackingFill {
    // Right from its first frame, so a card scrolled back into view never shows it empty for a moment.
    val fill = remember { BackingFill(overdub?.let { backingShare(it(), lengthMs, loop) } ?: 0f) }
    val captured by rememberUpdatedState(overdub)
    LaunchedEffect(overdub != null, lengthMs, loop) {
        while (true) {
            val now = captured ?: break
            // Waits while the app is out of view.
            withFrameMillis {
                fill.level = backingShare(now(), lengthMs, loop)
                fill.clockMs = it
            }
        }
    }
    return fill
}

/** Draws [fill]'s orange at [alpha]: a wave in front, a fainter one behind, a splash now and then; flat if [still]. */
internal fun DrawScope.drawBackingFill(fill: BackingFill, alpha: Float, still: Boolean) {
    val level = fill.level
    val waves = if (still) 0f else WaveHeight.toPx() * waveRoom(level)
    val top = size.height * (1f - level)
    val y = { x: Float, behind: Boolean -> top - waves * swell(x / size.width, fill.clockMs, behind) }
    for (behind in listOf(true, false)) {
        buildSurface(fill.surface, behind, y)
        drawPath(fill.surface, LoudOrange, alpha = alpha * if (behind) BACK_WAVE_ALPHA else 1f)
    }
    val (across, hop) = (if (waves > 0f) splashAt(fill.clockMs) else null) ?: return
    val x = across * size.width
    val rise = SplashHeight.toPx() * 4f * hop * (1f - hop) * waveRoom(level)
    for (side in listOf(-1f, 1f)) {
        drawCircle(
            LoudOrange,
            radius = DropSize.toPx() / 2f,
            center = Offset(x + side * SplashSpread.toPx() * hop, y(x, false) - rise),
            alpha = alpha * (1f - hop * hop),
        )
    }
}

/** Builds the orange's shape into [path]: from the bottom up to the surface given by [y]. */
private fun DrawScope.buildSurface(path: Path, behind: Boolean, y: (Float, Boolean) -> Float) {
    path.reset()
    path.moveTo(0f, size.height)
    var x = 0f
    while (x < size.width) {
        path.lineTo(x, y(x, behind))
        x += SURFACE_STEP_PX
    }
    path.lineTo(size.width, y(size.width, behind))
    path.lineTo(size.width, size.height)
    path.close()
}

/** How much of the waves' height there is room for at [level]: none at the very bottom or top, all in between. */
internal fun waveRoom(level: Float): Float = (minOf(level, 1f - level) / CALM_EDGE).coerceIn(0f, 1f)

/**
 * The surface's height at [across] (0..1 over the disc) at [clockMs], -1..1: two swells drifting opposite ways at
 * their own pace, so it rolls unevenly. The wave [behind] is the same water half a wave further on.
 */
internal fun swell(across: Float, clockMs: Long, behind: Boolean): Float {
    val t = clockMs / 1000f
    val turn = 2f * PI.toFloat() * across + if (behind) PI.toFloat() else 0f
    return 0.6f * sin(turn + t * SWELL_FAST) + 0.4f * sin(turn * SWELL_SPAN - t * SWELL_SLOW)
}

/**
 * A splash at [clockMs], if one is in the air: where it leapt from across the disc (kept off its curved sides),
 * and how far through its hop it is, 0..1. Each stretch of time rolls its own dice, the same every time it is asked.
 */
internal fun splashAt(clockMs: Long): Pair<Float, Float>? {
    val dice = Random(clockMs / SPLASH_EVERY_MS)
    if (dice.nextFloat() < SPLASH_SKIP) return null
    val start = (dice.nextFloat() * (SPLASH_EVERY_MS - SPLASH_MS)).toLong()
    val into = clockMs % SPLASH_EVERY_MS - start
    if (into !in 0 until SPLASH_MS) return null
    return 0.3f + 0.4f * dice.nextFloat() to into.toFloat() / SPLASH_MS
}
