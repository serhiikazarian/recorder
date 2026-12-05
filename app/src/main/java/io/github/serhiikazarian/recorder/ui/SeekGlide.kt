package io.github.serhiikazarian.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** How far the seek bar's thumb may move between two redraws, in pixels: too little to see as a step. */
private const val SEEK_STEP_PX = 0.5f

/** The longest the seek bar waits between two redraws, so the time under it still counts evenly. */
private const val SEEK_WAIT_MAX_MS = 50L

/** How gently the gliding thumb closes on the player's position: about two thirds of a small gap in this time. */
private const val SEEK_EASE_MS = 1_000f

/** The most the thumb's pace bends from the playback speed to close a gap, as a share of it: too little to see. */
private const val SEEK_BEND = 0.1f

/** How far from the thumb the player must read, for all of [SEEK_JUMP_AFTER_MS], before the thumb jumps to it. */
private const val SEEK_JUMP_MS = 1_000f

/** How long a far reading must last to be believed: the phone misreads for a moment after a start or a new speed. */
private const val SEEK_JUMP_AFTER_MS = 400L

/** How near the thumb a paused player must rest for the thumb to stay where it stopped. */
private const val SEEK_HOLD_MS = 500f

/** Whether a paused thumb at [shown] counts as resting where the player reads [player]. */
internal fun near(shown: Float, player: Float): Boolean = abs(player - shown) <= SEEK_HOLD_MS

/**
 * Where the seek bar's thumb is while a recording plays. It runs on the clock, at the playback speed, from where
 * it [start]s, and no reading of the player ever moves it: the phone reads the position unevenly at speeds other
 * than 1×, and wrongly for a moment after a start or a change of speed (Serj on 2.16: "jumps back sometimes after
 * being paused and resumed jitters"). A reading only bends the thumb's pace towards the player, by [SEEK_BEND] at
 * most, so the thumb never goes back and never stutters. It jumps only to a player that stays far off (never
 * back from the end), and a looped recording's thumb turns back to the start by itself.
 */
internal class SeekGlide(start: Float) {
    private var shown = start.toDouble()
    private var lastFrame: Long? = null
    private var report = 0f
    private var reportedAt = 0L
    private var farSince: Long? = null

    /**
     * Where to draw the thumb at [frameMs], the player last having read [reported], in a recording [end] long
     * that plays at [speed] times the clock and, if it [loops], starts again at [from] (the trim's start handle) on
     * reaching its end.
     */
    fun at(frameMs: Long, reported: Float, end: Float, speed: Float, loops: Boolean = false, from: Float = 0f): Float {
        val elapsed = frameMs - (lastFrame ?: frameMs)
        if (lastFrame == null || reported != report) {
            report = reported
            reportedAt = frameMs
        }
        lastFrame = frameMs
        val period = end - from
        val turns = loops && period > 0
        // Where the player is by now, going by its last reading and the time since, and how far that is from the thumb.
        val player = report + (frameMs - reportedAt) * speed.toDouble()
        val moved = shown + elapsed * speed
        var gap = player - moved
        // Round a loop the short way: just after the turn the two are a whole recording apart, and yet together.
        if (turns) gap -= period * round(gap / period)
        when {
            abs(gap) <= SEEK_JUMP_MS -> farSince = null
            farSince == null -> farSince = frameMs
        }
        // An unlooped thumb at the end waits there for the player: a jump back just before the card folds is a stutter.
        val jump = (turns || shown < end) && (farSince?.let { frameMs - it >= SEEK_JUMP_AFTER_MS } ?: false)
        val most = (SEEK_BEND * speed).toDouble()
        shown = if (jump) player else moved + elapsed * (gap / SEEK_EASE_MS).coerceIn(-most, most)
        shown = when {
            turns -> from + (shown - from).mod(period.toDouble())
            else -> shown.coerceIn(0.0, max(end, reported).toDouble())
        }
        return shown.toFloat()
    }
}

/**
 * How long the seek bar may wait before it is drawn again: the time its thumb takes over [SEEK_STEP_PX] of a
 * track [trackPx] wide, so a short recording is drawn every frame and a long one no oftener than it shows.
 */
internal fun glideWaitMs(durationMs: Long, trackPx: Int, speed: Float): Long {
    if (trackPx <= 0) return 0
    return (durationMs * SEEK_STEP_PX / (trackPx * speed)).toLong().coerceIn(0, SEEK_WAIT_MAX_MS)
}

/**
 * Keeps [thumb], the seek bar's own position. While [on] (playing, not dragged) it moves with the clock (see
 * [SeekGlide]), only while the bar is on screen, as frames are drawn. At rest it stays where it stopped, so a pause
 * does not twitch the thumb to the player's reading, until the player is elsewhere (a seek, the recording closed):
 * then it is null, and the bar shows the player's position.
 */
@Composable
internal fun SeekGlideEffect(playback: PlaybackUi, on: Boolean, thumb: MutableState<Float?>, trackPx: () -> Int) {
    val current by rememberUpdatedState(playback)
    LaunchedEffect(on) {
        if (!on) {
            val rest = thumb.value ?: return@LaunchedEffect
            snapshotFlow { current.id == null || !near(rest, current.positionMs().toFloat()) }.first { it }
            thumb.value = null
            return@LaunchedEffect
        }
        var glide = SeekGlide(thumb.value ?: current.positionMs().toFloat())
        while (true) {
            withFrameMillis { frame ->
                val reported = current.positionMs().toFloat()
                // A tap lets go of the thumb within one frame, so the glide never stopped: it starts afresh from the
                // tapped place (it went on from the old one, and only jumped after a second, 2.60).
                if (thumb.value == null) glide = SeekGlide(reported)
                val loops = current.id in current.looped
                thumb.value = glide.at(frame, reported, current.durationMs.toFloat(), current.speed, loops)
            }
            delay(glideWaitMs(current.durationMs, trackPx(), current.speed))
        }
    }
}
