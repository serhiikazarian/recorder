package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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

/** The shortest piece a recording can be trimmed down to. */
private const val MIN_LENGTH_MS = 1_000f

/** Keeps the handles where they were when the phone is turned. */
private val RangeSaver = Saver<ClosedFloatingPointRange<Float>, FloatArray>(
    save = { floatArrayOf(it.start, it.endInclusive) },
    restore = { it[0]..it[1] },
)

/**
 * Two handles cut off the start and the end of [recording]. The play button previews the
 * piece in between, using the app's own player, and stops at the end handle.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
        // Always from the start handle. A recording not yet open starts once loaded, already there.
        if (!opened) actions.togglePlay(recording)
        actions.seek(startMs)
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
                Spacer(Modifier.height(12.dp))
                val colors = SliderDefaults.colors(
                    activeTrackColor = MaterialTheme.colorScheme.onSurface,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                val marker = MaterialTheme.colorScheme.primary
                val thumb = @Composable {
                    Box(
                        Modifier
                            .size(22.dp)
                            .background(MaterialTheme.colorScheme.onSurface, CircleShape),
                    )
                }
                RangeSlider(
                    value = range,
                    onValueChange = { if (it.endInclusive - it.start >= MIN_LENGTH_MS) range = it },
                    valueRange = 0f..duration,
                    colors = colors,
                    startThumb = { thumb() },
                    endThumb = { thumb() },
                    track = { state ->
                        SliderDefaults.Track(
                            rangeSliderState = state,
                            // A dot marks where the preview is; read while drawing, so only it moves.
                            modifier = Modifier
                                .height(6.dp)
                                .drawWithContent {
                                    drawContent()
                                    if (opened) {
                                        val x = size.width * playback.positionMs() / duration
                                        drawCircle(marker, radius = 5.dp.toPx(), center = Offset(x, size.height / 2))
                                    }
                                },
                            colors = colors,
                            drawStopIndicator = null,
                            thumbTrackGapSize = 0.dp,
                        )
                    },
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
