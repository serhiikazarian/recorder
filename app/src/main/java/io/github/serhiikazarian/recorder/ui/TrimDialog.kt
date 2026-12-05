package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.Waveforms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The shortest piece a recording can be trimmed down to. */
internal const val MIN_LENGTH_MS = 1_000f

/** How near a handle the paused playback dot counts as sitting on it, where its time tag stays hidden. */
private const val HANDLE_SLACK_MS = 100L

/** The longest the waveform may take to read before the window gives up on it. */
private const val PEAKS_TIMEOUT_MS = 4_000L

/** Keeps the handles where they were when the phone is turned. */
private val RangeSaver = Saver<ClosedFloatingPointRange<Float>, FloatArray>(
    save = { floatArrayOf(it.start, it.endInclusive) },
    restore = { it[0]..it[1] },
)

/**
 * Two handles cut off the start and the end of [recording]. The play button previews the
 * piece in between, using the app's own player, and stops at the end handle. While it is
 * open, a red dot shows the playback position and can be dragged to move it.
 */
@Composable
internal fun TrimDialog(recording: Recording, playback: PlaybackUi, actions: RecorderActions, onDismiss: () -> Unit) {
    val duration = recording.durationMs.toFloat().coerceAtLeast(MIN_LENGTH_MS)
    var range by rememberSaveable(stateSaver = RangeSaver) { mutableStateOf(0f..duration) }
    val startMs = range.start.toLong()
    val endMs = range.endInclusive.toLong()
    val opened = playback.id == recording.id
    val previewing = opened && playback.playing
    val changed = startMs > 0 || endMs < recording.durationMs
    // Paused somewhere between the handles. The position is read only while paused, so playing
    // never recomposes the window.
    val pausedInside = opened && !previewing && tagShownAt(playback.positionMs(), startMs, endMs)

    val peaks by rememberPeaks(recording)

    // The player itself pauses at the end handle, to the millisecond, and lets go when this closes.
    LaunchedEffect(opened, endMs) { if (opened) actions.stopAt(endMs) }
    DisposableEffect(Unit) { onDispose { actions.stopAt(null) } }

    fun preview() {
        if (previewing) {
            actions.togglePlay(recording) // pauses
            return
        }
        // From the dot if it sits inside the kept part, otherwise from the start handle.
        val from = playback.positionMs().takeIf { opened && it in startMs until endMs } ?: startMs
        actions.playFrom(recording, from)
    }

    val close = {
        if (opened) actions.closePlayer()
        onDismiss()
    }

    AppDialog(
        onDismissRequest = close,
        title = stringResource(R.string.action_trim),
        text = {
            TrimLayout(recording.name, startMs, endMs, previewing, ::preview) {
                TrimBar(
                    duration = duration,
                    range = range,
                    onRangeChange = { range = it },
                    peaks = peaks,
                    dot = if (opened) ({ playback.positionMs().toFloat() }) else null,
                    playing = previewing,
                    speed = playback.speed,
                    showTime = pausedInside,
                    onSeek = actions.seek,
                    onHold = actions.hold,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    actions.trim(recording, startMs, endMs)
                    onDismiss()
                },
                enabled = changed,
            ) {
                Text(stringResource(R.string.action_save), style = BodyType, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), close) },
    )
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
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(PEAKS_TIMEOUT_MS) { Waveforms.load(context, recording) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** The recording's [name] over the trim [bar], the handles' times under it, and the play button. */
@Composable
private fun TrimLayout(
    name: String,
    startMs: Long,
    endMs: Long,
    previewing: Boolean,
    onPreview: () -> Unit,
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
        PreviewButton(previewing, onPreview, Modifier.align(Alignment.CenterHorizontally))
    }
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
