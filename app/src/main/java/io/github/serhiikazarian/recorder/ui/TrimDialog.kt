package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/** The shortest piece a recording can be trimmed down to. */
private const val MIN_LENGTH_MS = 1_000f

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
internal fun TrimDialog(
    recording: Recording,
    playback: PlaybackUi,
    actions: RecorderActions,
    onDismiss: () -> Unit,
) {
    val duration = recording.durationMs.toFloat().coerceAtLeast(MIN_LENGTH_MS)
    var range by rememberSaveable(stateSaver = RangeSaver) { mutableStateOf(0f..duration) }
    val startMs = range.start.toLong()
    val endMs = range.endInclusive.toLong()
    val opened = playback.id == recording.id
    val previewing = opened && playback.playing
    val changed = startMs > 0 || endMs < recording.durationMs

    LaunchedEffect(previewing, endMs) {
        while (previewing) {
            if (playback.positionMs() >= endMs) {
                actions.togglePlay(recording) // pauses
                break
            }
            delay(50)
        }
    }

    fun preview() {
        if (previewing) {
            actions.togglePlay(recording)
            return
        }
        // From the dot if it sits inside the kept part, otherwise from the start handle.
        // A recording not yet open starts once loaded, already there.
        val from = playback.positionMs().takeIf { opened && it in startMs until endMs } ?: startMs
        if (!opened) actions.togglePlay(recording)
        actions.seek(from)
        if (opened) actions.togglePlay(recording)
    }

    val close = {
        if (opened) actions.closePlayer()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.action_trim), fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    text = recording.name,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                TrimBar(
                    duration = duration,
                    range = range,
                    onRangeChange = { range = it },
                    dot = if (opened) ({ playback.positionMs().toFloat() }) else null,
                    onSeek = actions.seek,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Clock(startMs)
                    Clock(endMs - startMs, MaterialTheme.colorScheme.onSurface, FontWeight.SemiBold)
                    Clock(endMs)
                }
                Spacer(Modifier.height(12.dp))
                IconButton(
                    onClick = ::preview,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(52.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                ) {
                    Icon(
                        painter = painterResource(if (previewing) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = stringResource(if (previewing) R.string.action_pause else R.string.action_play),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(26.dp),
                    )
                }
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
                Text(stringResource(R.string.action_save), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), close) },
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

private enum class Grip { Start, End, Dot }

private val HandleRadius = 11.dp
private val DotRadius = 6.dp
private val TrackHeight = 6.dp

/**
 * A bar with a start and an end handle and, while [dot] is given, a red dot at the playback
 * position. A touch takes whichever of the three is nearest (a handle when tied) and drags it;
 * a dragged dot seeks where it is let go.
 */
@Composable
private fun TrimBar(
    duration: Float,
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    /** The playback position in ms; read while drawing, so its movement redraws only the bar. */
    dot: (() -> Float)?,
    onSeek: (Long) -> Unit,
) {
    val handleColor = MaterialTheme.colorScheme.onSurface
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val dotColor = MaterialTheme.colorScheme.primary
    var dragged by remember { mutableStateOf<Float?>(null) }
    // The gesture below outlives recompositions, so it reads the latest of these.
    val currentRange by rememberUpdatedState(range)
    val currentDot by rememberUpdatedState(dot)
    val currentOnRangeChange by rememberUpdatedState(onRangeChange)
    val currentOnSeek by rememberUpdatedState(onSeek)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .pointerInput(duration) {
                val inset = HandleRadius.toPx()
                fun msAt(x: Float) = ((x - inset) / (size.width - 2 * inset) * duration).coerceIn(0f, duration)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val touched = msAt(down.position.x)
                    val r = currentRange
                    val toHandle = min(abs(touched - r.start), abs(touched - r.endInclusive))
                    val grip = when {
                        currentDot?.let { abs(touched - it()) < toHandle } == true -> Grip.Dot
                        abs(touched - r.start) <= abs(touched - r.endInclusive) -> Grip.Start
                        else -> Grip.End
                    }
                    fun moveTo(ms: Float) {
                        val now = currentRange
                        when (grip) {
                            Grip.Start -> currentOnRangeChange(ms.coerceIn(0f, now.endInclusive - MIN_LENGTH_MS)..now.endInclusive)
                            Grip.End -> currentOnRangeChange(now.start..ms.coerceIn(now.start + MIN_LENGTH_MS, duration))
                            Grip.Dot -> dragged = ms.coerceIn(now.start, now.endInclusive)
                        }
                    }
                    moveTo(touched)
                    down.consume()
                    drag(down.id) {
                        moveTo(msAt(it.position.x))
                        it.consume()
                    }
                    dragged?.let { currentOnSeek(it.toLong()) }
                    dragged = null
                }
            },
    ) {
        val inset = HandleRadius.toPx()
        fun at(ms: Float) = Offset(inset + ms / duration * (size.width - 2 * inset), size.height / 2)
        val stroke = TrackHeight.toPx()
        drawLine(trackColor, at(0f), at(duration), stroke, StrokeCap.Round)
        drawLine(handleColor, at(range.start), at(range.endInclusive), stroke, StrokeCap.Round)
        drawCircle(handleColor, HandleRadius.toPx(), at(range.start))
        drawCircle(handleColor, HandleRadius.toPx(), at(range.endInclusive))
        (dragged ?: dot?.invoke())?.let { drawCircle(dotColor, DotRadius.toPx(), at(it)) }
    }
}

@Composable
private fun Clock(
    ms: Long,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    weight: FontWeight = FontWeight.Normal,
) {
    Text(
        text = formatClock(ms),
        color = color,
        fontSize = 13.sp,
        fontWeight = weight,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}
