package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import java.util.Calendar

@Composable
internal fun LibraryPane(
    recordings: List<Recording>?,
    playback: PlaybackUi,
    background: BackgroundStatus,
    actions: RecorderActions,
) {
    var renaming by remember { mutableStateOf<Recording?>(null) }
    var deleting by remember { mutableStateOf<Recording?>(null) }
    val background = MaterialTheme.colorScheme.background

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") { Header(count = recordings?.size ?: 0, onSetup = actions.openBackgroundSetup) }
            if (background.needsAttention) {
                item(key = "background") {
                    BackgroundBanner(
                        status = background,
                        onClick = actions.openBackgroundSetup,
                        modifier = Modifier.animateItem(fadeInSpec = tween(260, easing = EaseOutSoft), fadeOutSpec = tween(180)),
                    )
                }
            }
            items(recordings.orEmpty(), key = { it.id }) { recording ->
                RecordingCard(
                    recording = recording,
                    playback = playback.takeIf { it.id == recording.id },
                    actions = actions,
                    onRename = { renaming = recording },
                    onDelete = { deleting = recording },
                    // New cards fade in, removed ones fade out, the rest slide softly into place.
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(260, easing = EaseOutSoft),
                        placementSpec = spring(
                            dampingRatio = 0.85f,
                            stiffness = Spring.StiffnessMediumLow,
                            visibilityThreshold = IntOffset.VisibilityThreshold,
                        ),
                        fadeOutSpec = tween(180),
                    ),
                )
            }
        }
        if (recordings != null && recordings.isEmpty()) EmptyState()

        // Cards dissolve into the background above the record button instead of being cut off.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(28.dp)
                .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background))),
        )
    }

    renaming?.let { recording ->
        RenameDialog(
            initial = recording.name,
            onConfirm = { name ->
                renaming = null
                if (name != recording.name) actions.rename(recording, name)
            },
            onDismiss = { renaming = null },
        )
    }
    deleting?.let { recording ->
        ConfirmDialog(
            title = stringResource(R.string.delete_title),
            text = stringResource(R.string.delete_text, recording.name),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                deleting = null
                actions.delete(recording)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun Header(count: Int, onSetup: () -> Unit) {
    Column(Modifier.padding(start = 24.dp, end = 12.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.app_name),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 40.sp,
                lineHeight = 46.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                modifier = Modifier.weight(1f),
            )
            // Always reachable, also after the banner has gone.
            IconButton(onClick = onSetup) {
                Icon(
                    painter = painterResource(R.drawable.ic_battery),
                    contentDescription = stringResource(R.string.background_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (count > 0) {
            Text(
                text = pluralStringResource(R.plurals.recordings_count, count, count),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 16.sp,
            )
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(104.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_mic),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.empty_title),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.empty_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingCard(
    recording: Recording,
    playback: PlaybackUi?,
    actions: RecorderActions,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val current = playback != null
    val playing = playback?.playing == true
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(
                onClickLabel = stringResource(if (playing) R.string.action_pause else R.string.action_play),
            ) { actions.togglePlay(recording) },
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The play disc turns glossy red when its recording is the current one.
            val red by animateFloatAsState(if (current) 1f else 0f, tween(280, easing = EaseOutSoft), label = "red")
            val plain = MaterialTheme.colorScheme.surfaceContainerHighest
            val tint by animateColorAsState(
                if (current) Color.White else MaterialTheme.colorScheme.onSurface,
                tween(280),
                label = "tint",
            )
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .drawBehind {
                        drawRect(plain)
                        if (red > 0f) {
                            drawRect(glossyRed(size.height), alpha = red)
                            drawRect(sheen(size.width, size.height, 0.22f), alpha = red)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = {
                        (fadeIn(tween(160, 40)) + scaleIn(spring(0.6f, 600f), initialScale = 0.6f))
                            .togetherWith(fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.6f))
                    },
                    label = "playIcon",
                ) { isPlaying ->
                    Icon(
                        painter = painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = recording.name,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val added = remember(recording.addedAtMs) { formatAdded(context, recording.addedAtMs) }
                val size = Formatter.formatShortFileSize(context, recording.sizeBytes)
                Text(
                    text = "${formatClock(recording.durationMs)}  ·  $added  ·  $size",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more),
                        contentDescription = stringResource(R.string.action_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    MenuItem(R.string.action_rename, R.drawable.ic_edit) {
                        menuOpen = false
                        onRename()
                    }
                    MenuItem(R.string.action_share, R.drawable.ic_share) {
                        menuOpen = false
                        actions.share(recording)
                    }
                    MenuItem(R.string.action_delete, R.drawable.ic_delete) {
                        menuOpen = false
                        onDelete()
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = current,
            enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) +
                fadeIn(tween(220, delayMillis = 60)),
            exit = shrinkVertically(tween(220, easing = EaseOutSoft)) + fadeOut(tween(120)),
        ) {
            val shown = playback ?: PlaybackUi()
            var dragged by remember { mutableStateOf<Float?>(null) }
            val duration = shown.durationMs.coerceAtLeast(1).toFloat()
            val position = dragged ?: shown.positionMs.toFloat().coerceIn(0f, duration)
            Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
                val colors = SliderDefaults.colors(
                    activeTrackColor = MaterialTheme.colorScheme.onSurface,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                Slider(
                    value = position,
                    onValueChange = { dragged = it },
                    onValueChangeFinished = {
                        dragged?.let { actions.seek(it.toLong()) }
                        dragged = null
                    },
                    valueRange = 0f..duration,
                    colors = colors,
                    thumb = {
                        Box(
                            Modifier
                                .size(22.dp)
                                .background(MaterialTheme.colorScheme.onSurface, CircleShape),
                        )
                    },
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TimeLabel(formatClock(position.toLong()))
                    TimeLabel(formatClock(shown.durationMs))
                }
            }
        }
    }
}

@Composable
private fun TimeLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 13.sp,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}

@Composable
private fun MenuItem(label: Int, icon: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label), fontSize = 16.sp) },
        leadingIcon = {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
        },
        onClick = onClick,
    )
}

/** "2 Dec, 11:20"; the year only appears for recordings from another year. */
private fun formatAdded(context: Context, timeMs: Long): String {
    val thisYear = Calendar.getInstance().get(Calendar.YEAR)
    val thatYear = Calendar.getInstance().apply { timeInMillis = timeMs }.get(Calendar.YEAR)
    val year = if (thisYear == thatYear) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR
    return DateUtils.formatDateTime(
        context,
        timeMs,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH or year,
    )
}
