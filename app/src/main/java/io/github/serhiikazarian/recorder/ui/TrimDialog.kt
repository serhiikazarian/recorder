package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.EmptyEdges
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.Recordings
import io.github.serhiikazarian.recorder.Waveforms
import io.github.serhiikazarian.recorder.readPeaks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The shortest piece a recording can be trimmed down to. */
internal const val MIN_LENGTH_MS = 1_000f

/** How near a handle the paused playback dot counts as sitting on it, where its time tag stays hidden. */
private const val HANDLE_SLACK_MS = 100L

/** The loop sign beside the play button, and the room round it that takes a tap. */
private val LoopSize = 24.dp
private val LoopPadding = 12.dp

/** The loop sign sits a little left of its half's centre, by eye (Serj, 2.41, 2.43). */
private val LoopShift = (-8).dp

/** The longest the waveform may take to read before the window gives up on it. */
private const val PEAKS_TIMEOUT_MS = 4_000L

/** Keeps the handles where they were when the phone is turned. */
private val RangeSaver = Saver<ClosedFloatingPointRange<Float>, FloatArray>(
    save = { floatArrayOf(it.start, it.endInclusive) },
    restore = { it[0]..it[1] },
)

/**
 * Two handles cut off the start and the end of [recording]. The play button previews the
 * piece in between, using the app's own player, and stops at the end handle, or loops back to the start one.
 * Beside it the card's speed pill and a loop switch. While it is open, a red dot shows the playback position and
 * can be dragged to move it.
 */
@Composable
internal fun TrimDialog(recording: Recording, playback: PlaybackUi, actions: RecorderActions, onDismiss: () -> Unit) {
    val duration = recording.durationMs.toFloat().coerceAtLeast(MIN_LENGTH_MS)
    var range by rememberSaveable(stateSaver = RangeSaver) { mutableStateOf(0f..duration) }
    val startMs = range.start.toLong()
    val endMs = range.endInclusive.toLong()
    val opened = playback.id == recording.id
    val previewing = opened && playback.playing
    val looping = recording.id in playback.looped
    val changed = startMs > 0 || endMs < recording.durationMs
    // Paused somewhere between the handles. Read only while paused, so playing never recomposes the window.
    val pausedInside = opened && !previewing && tagShownAt(playback.positionMs(), startMs, endMs)
    val peaks by rememberPeaks(recording)
    var closeUpRead by remember(recording) { mutableStateOf(false) }
    val finePeaks by rememberFinePeaks(recording, after = peaks != null) { closeUpRead = true }

    // The player itself pauses at the end handle, or loops back to the start one; it lets go when this closes.
    LaunchedEffect(opened, startMs, endMs) { if (opened) actions.stopAt(startMs..endMs) }
    DisposableEffect(Unit) { onDispose { actions.stopAt(null) } }

    val preview = { preview(recording, playback, actions, startMs, endMs) }

    // However it closes, the player lets go: a speed chosen here is never the next recording's.
    val close = {
        actions.closePlayer()
        onDismiss()
    }

    AppDialog(
        onDismissRequest = close,
        title = stringResource(R.string.action_trim),
        text = {
            val controls = @Composable {
                TrimControls(previewing, preview, playback.speed, actions.cycleSpeed, looping) {
                    actions.toggleLoop(recording)
                }
            }
            TrimLayout(recording.name, startMs, endMs, controls) {
                TrimBar(
                    duration = duration,
                    range = range,
                    onRangeChange = { range = it },
                    peaks = peaks,
                    finePeaks = finePeaks,
                    dot = if (opened) ({ playback.positionMs().toFloat() }) else null,
                    playing = previewing,
                    speed = playback.speed,
                    looping = looping,
                    showTime = pausedInside,
                    onSeek = actions.seek,
                    onHold = actions.hold,
                    edges = rememberEdges(recording) { closeUpRead }.value,
                )
            }
        },
        confirmButton = {
            MainButton(stringResource(R.string.action_save), {
                actions.trim(recording, startMs, endMs)
                close()
            }, enabled = changed)
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), close) },
    )
}

/**
 * Pauses the preview of [recording], or plays it: from the dot if it sits inside the kept part, [startMs] until
 * [endMs], otherwise from the start handle.
 */
private fun preview(recording: Recording, playback: PlaybackUi, actions: RecorderActions, startMs: Long, endMs: Long) {
    val opened = playback.id == recording.id
    if (opened && playback.playing) {
        actions.togglePlay(recording) // pauses
        return
    }
    val from = playback.positionMs().takeIf { opened && it in startMs until endMs } ?: startMs
    actions.playFrom(recording, from)
}

/**
 * The loudness slices of [recording], for its waveform. Usually prepared already (see
 * Waveforms.preload) and there at once; otherwise read when the window opens, and given up on if it
 * closes first. Null until then, and for good past [PEAKS_TIMEOUT_MS]: the bar then stands alone.
 */
@Composable
private fun rememberPeaks(recording: Recording): State<FloatArray?> {
    val context = LocalContext.current
    return produceState(Waveforms.inMemory(recording), recording) {
        if (value == null) value = readOrNull { Waveforms.load(context, recording) }
    }
}

/**
 * The waveform of [recording] [MAX_ZOOM] times finer, for a close look when zoomed in; read only [after] the usual
 * one is there, so the window opens as quickly as ever, and kept only while it is open. [onRead] once read or given up.
 */
@Composable
private fun rememberFinePeaks(recording: Recording, after: Boolean, onRead: () -> Unit): State<FloatArray?> {
    val context = LocalContext.current
    return produceState<FloatArray?>(null, recording, after) {
        if (!after) return@produceState
        value = readOrNull { readPeaks(context, recording.uri, Waveforms.SLICES * MAX_ZOOM) }
        onRead()
    }
}

/**
 * The empty ends of [recording] ([EmptyEdges]), looked for off the main thread as the window opens, and given up on
 * if it closes first. Null until found, and when there are none or they cannot be read: Trim then works as ever.
 * Given once the window has done its reading too ([read], or [PEAKS_TIMEOUT_MS] at most), so their slow red fades
 * run on a phone free of it (Serj: they seemed to "jitter or struggle").
 */
@Composable
private fun rememberEdges(recording: Recording, read: () -> Boolean): State<EmptyEdges?> {
    val context = LocalContext.current
    val currentRead by rememberUpdatedState(read)
    return produceState<EmptyEdges?>(null, recording) {
        val found = withContext(Dispatchers.IO) {
            try {
                // Trimmed once already: its ends are as the user left them.
                if (Recordings.trimmed(context, recording.uri)) {
                    null
                } else {
                    EmptyEdges.find(context, recording.uri, recording.durationMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        if (found != null) withTimeoutOrNull(PEAKS_TIMEOUT_MS) { snapshotFlow { currentRead() }.first { it } }
        value = found
    }
}

/** What [read] reads, off the main thread; null if it fails or takes longer than [PEAKS_TIMEOUT_MS]. */
private suspend fun readOrNull(read: suspend () -> FloatArray): FloatArray? = withContext(Dispatchers.IO) {
    try {
        withTimeoutOrNull(PEAKS_TIMEOUT_MS) { read() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/** The recording's [name] over the trim [bar], the handles' times under it, and the [controls] under them. */
@Composable
private fun TrimLayout(
    name: String,
    startMs: Long,
    endMs: Long,
    controls: @Composable () -> Unit,
    bar: @Composable () -> Unit,
) {
    Column {
        Text(
            text = name,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = NoteType,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        bar()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TimeLabel(startMs)
            TimeLabel(endMs)
        }
        Spacer(Modifier.height(12.dp))
        controls()
    }
}

/**
 * The play button between the card's speed pill on the left and the loop sign on the right, each in a third of
 * the width, so the play button stays centred whatever the speed shows.
 */
@Composable
private fun TrimControls(
    previewing: Boolean,
    onPreview: () -> Unit,
    speed: Float,
    onSpeed: () -> Unit,
    looping: Boolean,
    onLoop: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { SpeedButton(speed, onSpeed) }
        PreviewButton(previewing, onPreview, Modifier)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { LoopButton(looping, onLoop) }
    }
}

/** The loop sign from a looping card, lit while [looping], dim while not; a tap turns the loop on or off. */
@Composable
private fun LoopButton(looping: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Icon(
        painter = painterResource(R.drawable.ic_repeat),
        contentDescription = stringResource(R.string.action_loop),
        tint = if (looping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .offset(x = LoopShift)
            .clip(CircleShape)
            .toggleable(looping, role = Role.Switch) {
                haptics.toggle(on = it)
                onClick()
            }
            .padding(LoopPadding)
            .size(LoopSize),
    )
}

/** Plays the kept part, or pauses it while [previewing]. */
@Composable
private fun PreviewButton(previewing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(52.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
    ) {
        Icon(
            painter = painterResource(if (previewing) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = stringResource(
                if (previewing) R.string.action_pause else R.string.action_play,
            ),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
        )
    }
}

/**
 * Whether the paused playback dot at [positionMs] shows its time: only between the handles, not on
 * either. At a handle the tag would only flash up as playback stops there or starts again from there.
 */
internal fun tagShownAt(positionMs: Long, startMs: Long, endMs: Long): Boolean =
    positionMs > startMs + HANDLE_SLACK_MS && positionMs < endMs - HANDLE_SLACK_MS
