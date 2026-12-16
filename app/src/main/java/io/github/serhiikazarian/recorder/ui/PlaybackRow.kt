package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.PlayRules
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import io.github.serhiikazarian.recorder.shownLength

/** How softly the playback row opens under a card (1 = no bounce). */
private const val SEEK_ROW_DAMPING = 0.9f

/** How fast the playback row fades in. */
private const val SEEK_ROW_MS = 220

/** How long the playback row waits to fade in, so it opens first. */
private const val SEEK_ROW_FADE_DELAY_MS = 60

/** How long the playback row takes to fold away: slow enough to read as one soft move, also when a play ends. */
private const val SEEK_ROW_FOLD_MS = 380

/** How fast the playback row fades out as it folds. */
private const val SEEK_ROW_FADE_OUT_MS = 240

/** How much bigger the seek bar's thumb is drawn while a finger holds it: Serj chose "Only the round knob" (2.12). */
private const val THUMB_HELD_SCALE = 1.35f

/** How springy the seek bar's thumb grows and shrinks back (1 = no bounce). */
private const val THUMB_DAMPING = 0.6f

/** How far the seek bar and the times under it sit above their place, drawn and touched alike: Serj asked for
 * "a tiny miniscule bit higher" (2.18). The card keeps its size. */
private val SeekRowLift = 4.dp

/** The seek bar for [playback], unfolding under the card while [visible] and folding away after. */
@Composable
internal fun ColumnScope.PlaybackRow(
    recording: Recording,
    playback: PlaybackUi?,
    visible: Boolean,
    locked: Boolean,
    actions: RecorderActions,
) {
    // Folding away once closed, the row still shows its recording, not an empty bar at 0:00.
    var shown by remember { mutableStateOf(playback ?: PlaybackUi()) }
    if (playback != null) shown = playback
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(spring(dampingRatio = SEEK_ROW_DAMPING, stiffness = Spring.StiffnessMediumLow)) +
            fadeIn(tween(SEEK_ROW_MS, delayMillis = SEEK_ROW_FADE_DELAY_MS)),
        exit = shrinkVertically(tween(SEEK_ROW_FOLD_MS, easing = EaseInOutSoft)) +
            fadeOut(tween(SEEK_ROW_FADE_OUT_MS, easing = EaseOutSoft)),
    ) {
        // The card's own length while the file the player opened is the same sound, a few ms longer ([shownLength]).
        val opened = shown.durationMs.takeIf { it > 0 }
        val lengthMs = opened?.let { shownLength(recording.durationMs, it) } ?: recording.durationMs
        SeekRow(shown, lengthMs, closed = playback == null, enabled = !locked, actions = actions) {
            actions.scrub(recording, it)
        }
    }
}

/** Tells [onHeld] whether a finger is down on this. It only watches: the touch goes on to what is under it. */
private fun Modifier.watchHeld(onHeld: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onHeld(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onHeld(false)
        }
    }
}

/** The seek bar's round thumb, bigger while [held]: only drawn bigger, so the bar and its card keep their size. */
@Composable
private fun SeekThumb(held: Boolean) {
    val scale by animateFloatAsState(
        if (held) THUMB_HELD_SCALE else 1f,
        if (reduceMotion()) snap() else spring(dampingRatio = THUMB_DAMPING, stiffness = Spring.StiffnessMedium),
        label = "thumbScale",
    )
    Box(
        Modifier
            .size(22.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(MaterialTheme.colorScheme.onSurface, CircleShape),
    )
}

/**
 * The seek bar and times under the current recording; dragging it plays a scrub sound. While playing, the
 * thumb glides (see [SeekGlideEffect]); a drag stops the glide, and letting go starts it afresh from the new place.
 * The thumb grows while a finger is on the bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekRow(
    playback: PlaybackUi,
    lengthMs: Long,
    closed: Boolean,
    enabled: Boolean,
    actions: RecorderActions,
    onScrub: (Long) -> Unit,
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val glided = remember { mutableStateOf<Float?>(null) }
    var trackPx by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    val on = playback.playing && !playback.still && dragged == null && !closed
    SeekGlideEffect(playback, on, glided) { trackPx }
    val duration = playback.durationMs.coerceAtLeast(1).toFloat()
    val live = dragged ?: (glided.value ?: playback.positionMs().toFloat()).coerceIn(0f, duration)
    // Its player closed, the thumb stays where it last was while the row folds away.
    val kept = remember(closed) { live }
    val position = if (closed) kept else live
    val haptics = LocalHapticFeedback.current
    Column(Modifier.offset(y = -SeekRowLift).padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
        val colors = SliderDefaults.colors(
            activeTrackColor = MaterialTheme.colorScheme.onSurface,
            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Slider(
            value = position,
            onValueChange = {
                if (dragged == null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) // Scrub starts.
                dragged = it
                onScrub(it.toLong())
            },
            onValueChangeFinished = {
                dragged?.let { actions.seek(it.toLong()) }
                dragged = null
                glided.value = null
            },
            modifier = Modifier.onSizeChanged { trackPx = it.width }.watchHeld { held = it },
            enabled = enabled,
            valueRange = 0f..duration,
            colors = colors,
            thumb = { SeekThumb(held && enabled) },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    modifier = Modifier.height(6.dp),
                    colors = colors,
                    drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp,
                )
            },
        )
        // The pill sits on one line with the times: their middles level.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeLabel(PlayRules.shownPosition(position.toLong(), playback.durationMs, lengthMs))
            if (enabled) SpeedButton(playback.speed, actions.cycleSpeed)
            TimeLabel(lengthMs)
        }
    }
}

/** A time in the app's small style, with digits of equal width so it does not jitter as it counts. */
@Composable
internal fun TimeLabel(ms: Long, modifier: Modifier = Modifier) {
    Text(
        text = formatClock(ms),
        modifier = modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = SmallType.merge(Digits),
    )
}
