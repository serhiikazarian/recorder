package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyItemScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.epochDay
import io.github.serhiikazarian.recorder.formatClock
import java.time.LocalDate
import java.time.ZoneId

/** Survives rotation and the app being sent to the background. */
private val SelectionSaver = Saver<Set<Long>, LongArray>(
    save = { it.toLongArray() },
    restore = { it.toSet() },
)

/** The same for a set that may be absent (no delete dialog open). */
private val IdsSaver = Saver<Set<Long>?, LongArray>(
    save = { it?.toLongArray() },
    restore = { it.toSet() },
)

@Composable
internal fun LibraryPane(
    recordings: List<Recording>?,
    playback: PlaybackUi,
    setup: BackgroundStatus,
    actions: RecorderActions,
    initialSelection: Set<Long> = emptySet(),
) {
    // Kept by id, so the rename and delete dialogs stay open when the phone is turned.
    var renamingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var trimmingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingIds by rememberSaveable(stateSaver = IdsSaver) { mutableStateOf<Set<Long>?>(null) }
    // Long-pressing a recording starts selection mode; it ends when nothing is selected.
    var selected by rememberSaveable(stateSaver = SelectionSaver) { mutableStateOf(initialSelection) }
    val selecting = selected.isNotEmpty()
    val list = recordings.orEmpty()
    // Newest first already, so each day's recordings arrive together and in order.
    val days = remember(list) { list.groupBy { epochDay(it.addedAtMs) } }
    val today = epochDay(System.currentTimeMillis())
    val renaming = renamingId?.let { id -> list.find { it.id == id } }
    val trimming = trimmingId?.let { id -> list.find { it.id == id } }
    val deleting = deletingIds?.let { ids -> list.filter { it.id in ids } }?.takeIf { it.isNotEmpty() }
    val haptics = LocalHapticFeedback.current
    val background = MaterialTheme.colorScheme.background

    // A recording deleted or renamed away elsewhere drops out of the selection.
    LaunchedEffect(recordings) {
        if (recordings != null && selected.isNotEmpty()) {
            val ids = recordings.mapTo(HashSet()) { it.id }
            if (!ids.containsAll(selected)) selected = selected.filterTo(HashSet()) { it in ids }
        }
    }
    BackHandler(enabled = selecting) { selected = emptySet() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            // A tap on empty space, not on a card or button, puts the playing recording away.
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(selecting) { if (!selecting) detectTapGestures { actions.closePlayer() } },
            contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                // Fades out under the selection bar instead of peeking out below it.
                val headerAlpha by animateFloatAsState(if (selecting) 0f else 1f, tween(180), label = "header")
                Header(
                    onSetup = actions.openBackgroundSetup,
                    onUpdates = actions.checkForUpdates,
                    modifier = Modifier.graphicsLayer { alpha = headerAlpha },
                )
            }
            if (setup.needsAttention) {
                item(key = "background") {
                    BackgroundBanner(
                        status = setup,
                        onClick = actions.openBackgroundSetup,
                        modifier = listItem(),
                    )
                }
            }
            days.entries.forEachIndexed { index, (day, group) ->
                item(key = "day $day") {
                    DayHeader(day, today, first = index == 0, modifier = listItem())
                }
                items(group, key = { it.id }) { recording ->
                    val isSelected = recording.id in selected
                    RecordingCard(
                        recording = recording,
                        playback = playback.takeIf { it.id == recording.id },
                        looping = recording.id in playback.looped,
                        overdubbing = recording.id == playback.overdubId,
                        actions = actions,
                        selection = if (selecting) isSelected else null,
                        onToggleSelect = {
                            // Long-press already buzzes on its own; a tap in selection mode gets a lighter tick.
                            if (selecting) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            selected = if (isSelected) selected - recording.id else selected + recording.id
                        },
                        onRename = { renamingId = recording.id },
                        onTrim = { trimmingId = recording.id },
                        onDelete = { deletingIds = setOf(recording.id) },
                        modifier = listItem(),
                    )
                }
            }
        }

        // Cards dissolve into the background above the record button instead of being cut off.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(28.dp)
                .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background))),
        )

        // Slides down over the title, so the cards never jump when selection starts.
        // The count is remembered so the bar does not read "0 selected" while it slides away.
        val lastCount = remember { IntArray(1) { 1 } }
        if (selecting) lastCount[0] = selected.size
        AnimatedVisibility(
            visible = selecting,
            enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) { -it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(200, easing = EaseOutSoft)) { -it } + fadeOut(tween(160)),
        ) {
            val allSelected = list.isNotEmpty() && selected.size >= list.size
            SelectionBar(
                count = lastCount[0],
                allSelected = allSelected,
                onClose = { selected = emptySet() },
                onSelectAll = { selected = if (allSelected) emptySet() else list.mapTo(HashSet()) { it.id } },
                onShare = { actions.share(list.filter { it.id in selected }) },
                onDelete = { deletingIds = selected },
            )
        }
    }

    trimming?.let { recording ->
        TrimDialog(recording, playback, actions, onDismiss = { trimmingId = null })
    }
    renaming?.let { recording ->
        RenameDialog(
            initial = recording.name,
            onConfirm = { name ->
                renamingId = null
                if (name != recording.name) actions.rename(recording, name)
            },
            onDismiss = { renamingId = null },
        )
    }
    deleting?.let { doomed ->
        val single = doomed.singleOrNull()
        ConfirmDialog(
            title = if (single != null) {
                stringResource(R.string.delete_title)
            } else {
                pluralStringResource(R.plurals.delete_many_title, doomed.size, doomed.size)
            },
            text = if (single != null) {
                stringResource(R.string.delete_text, single.name)
            } else {
                stringResource(R.string.delete_many_text)
            },
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                deletingIds = null
                selected = selected - doomed.mapTo(HashSet()) { it.id }
                actions.delete(doomed)
            },
            onDismiss = { deletingIds = null },
        )
    }
}

/** New items fade in, removed ones fade out, the rest slide softly into place. */
private fun LazyItemScope.listItem(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(260, easing = EaseOutSoft),
    placementSpec = spring(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    ),
    fadeOutSpec = tween(180),
)

/** A quiet label above each day's recordings: "Today", "Yesterday", "2 December". */
@Composable
private fun DayHeader(day: Long, today: Long, first: Boolean, modifier: Modifier = Modifier) {
    val label = when (day) {
        today -> stringResource(R.string.day_today)
        today - 1 -> stringResource(R.string.day_yesterday)
        else -> formatDay(LocalContext.current, day, today)
    }
    Text(
        text = label,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .padding(start = 30.dp, end = 30.dp, top = if (first) 0.dp else 12.dp)
            .semantics { heading() },
    )
}

/** "2 December", with the year only for another year; ordered and spelled for the phone's language. */
private fun formatDay(context: Context, day: Long, today: Long): String {
    val date = LocalDate.ofEpochDay(day)
    val sameYear = date.year == LocalDate.ofEpochDay(today).year
    val year = if (sameYear) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR
    val ms = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or year)
}

@Composable
private fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(background)
                // Takes every touch on the bar, so nothing underneath reacts to it.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton(R.drawable.ic_close, R.string.action_close_selection, onClose)
            Spacer(Modifier.width(4.dp))
            // The number rolls up when it grows and down when it shrinks.
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically(tween(200, easing = EaseOutSoft)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(200)))
                        .togetherWith(slideOutVertically(tween(160)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(120)))
                },
                modifier = Modifier.weight(1f),
                label = "count",
            ) { shown ->
                Text(
                    text = pluralStringResource(R.plurals.selected_count, shown, shown),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Lit up while everything is selected; pressing it then clears the selection.
            val lit by animateColorAsState(
                if (allSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                tween(200),
                label = "selectAll",
            )
            BarButton(
                icon = R.drawable.ic_select_all,
                label = if (allSelected) R.string.action_deselect_all else R.string.action_select_all,
                onClick = onSelectAll,
                modifier = Modifier.background(lit, CircleShape),
            )
            BarButton(R.drawable.ic_share, R.string.action_share, onShare)
            BarButton(R.drawable.ic_delete, R.string.action_delete, onDelete)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(Brush.verticalGradient(listOf(background, background.copy(alpha = 0f)))),
        )
    }
}

@Composable
private fun BarButton(icon: Int, label: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(label),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Header(onSetup: () -> Unit, onUpdates: () -> Unit, modifier: Modifier = Modifier) {
    // end = the card's 16 dp inset + its row's 4 dp, so this ⋮ lines up with the cards' ⋮.
    Row(
        modifier.padding(start = 24.dp, end = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 40.sp,
            lineHeight = 46.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.8).sp,
            modifier = Modifier.weight(1f),
        )
        // The screen-off setup lives here, so it stays reachable after the banner has gone.
        var menuOpen by remember { mutableStateOf(false) }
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
                MenuItem(R.string.background_title, R.drawable.ic_battery) {
                    menuOpen = false
                    onSetup()
                }
                MenuItem(R.string.action_updates, R.drawable.ic_update) {
                    menuOpen = false
                    onUpdates()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingCard(
    recording: Recording,
    playback: PlaybackUi?,
    looping: Boolean,
    /** A new recording is being made over this one. */
    overdubbing: Boolean,
    actions: RecorderActions,
    /** Null outside selection mode; otherwise whether this card is selected. */
    selection: Boolean?,
    onToggleSelect: () -> Unit,
    onRename: () -> Unit,
    onTrim: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selecting = selection != null
    val checked = selection == true
    val current = playback != null
    val playing = playback?.playing == true
    var menuOpen by remember { mutableStateOf(false) }

    // A selected card lifts to a lighter shade and settles in a touch, like a key pressed down.
    val cardColor by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
        tween(200),
        label = "card",
    )
    val cardScale by animateFloatAsState(
        if (checked) 0.97f else 1f,
        spring(dampingRatio = 0.6f, stiffness = 600f),
        label = "cardScale",
    )

    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .clip(RoundedCornerShape(28.dp))
            .drawBehind { drawRect(cardColor) }
            .semantics { if (selecting) selected = checked }
            .combinedClickable(
                onClickLabel = when {
                    selecting -> null
                    playing -> stringResource(R.string.action_pause)
                    else -> stringResource(R.string.action_play)
                },
                onLongClickLabel = stringResource(R.string.action_select),
                role = if (selecting) Role.Checkbox else null,
                onLongClick = {
                    // Long-press on a card that is already selected leaves it selected.
                    if (!checked) onToggleSelect()
                },
                onClick = { if (selecting) onToggleSelect() else actions.togglePlay(recording) },
            ),
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The play disc turns glossy red when its recording is the current one, and in
            // selection mode it becomes a check box that turns red with a white tick.
            val lit = if (selecting) checked else current || overdubbing
            val red by animateFloatAsState(if (lit) 1f else 0f, tween(280, easing = EaseOutSoft), label = "red")
            val plain = MaterialTheme.colorScheme.surfaceContainerHighest
            val tint by animateColorAsState(
                if (lit) Color.White else MaterialTheme.colorScheme.onSurface,
                tween(280),
                label = "tint",
            )
            val disc = when {
                selecting && checked -> Disc.Checked
                selecting -> Disc.Unchecked
                overdubbing -> Disc.Overdub
                playing -> Disc.Pause
                else -> Disc.Play
            }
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
                    targetState = disc,
                    transitionSpec = {
                        (fadeIn(tween(160, 40)) + scaleIn(spring(0.6f, 600f), initialScale = 0.6f))
                            .togetherWith(fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.6f))
                    },
                    label = "discIcon",
                ) { shown ->
                    when (shown) {
                        Disc.Unchecked -> Box(
                            Modifier
                                .size(24.dp)
                                .border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                        )
                        else -> Icon(
                            painter = painterResource(
                                when (shown) {
                                    Disc.Checked -> R.drawable.ic_check
                                    Disc.Overdub -> R.drawable.ic_mic
                                    Disc.Pause -> R.drawable.ic_pause
                                    else -> R.drawable.ic_play
                                },
                            ),
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = recording.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // A name too long to fit slides past once when its recording starts playing.
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(if (current && !selecting) Modifier.basicMarquee(iterations = 1) else Modifier),
                    )
                    // Stays beside the name while the recording repeats; tapping it turns that off.
                    // It pops in place rather than sliding open: a widening icon would squeeze a long
                    // name frame by frame, and its "…" would flicker as it re-trimmed.
                    AnimatedVisibility(
                        visible = looping,
                        enter = fadeIn(tween(160)) + scaleIn(spring(0.6f, 600f), initialScale = 0.6f),
                        exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.6f),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_repeat),
                            contentDescription = stringResource(R.string.action_loop_off),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !selecting, role = Role.Button) { actions.toggleLoop(recording) }
                                .padding(4.dp)
                                .size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatClock(recording.durationMs),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // The menu steps aside in selection mode; the bar at the top takes over.
            val menuAlpha by animateFloatAsState(if (selecting) 0f else 1f, tween(160), label = "menu")
            Box(Modifier.graphicsLayer { alpha = menuAlpha }) {
                IconButton(onClick = { menuOpen = true }, enabled = !selecting) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more),
                        contentDescription = stringResource(R.string.action_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen && !selecting,
                    onDismissRequest = { menuOpen = false },
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    MenuItem(R.string.action_loop, R.drawable.ic_repeat, checked = looping) {
                        menuOpen = false
                        actions.toggleLoop(recording)
                    }
                    MenuItem(R.string.action_overdub, R.drawable.ic_mic) {
                        menuOpen = false
                        actions.overdub(recording)
                    }
                    MenuItem(R.string.action_trim, R.drawable.ic_cut) {
                        menuOpen = false
                        onTrim()
                    }
                    MenuItem(R.string.action_rename, R.drawable.ic_edit) {
                        menuOpen = false
                        onRename()
                    }
                    MenuItem(R.string.action_share, R.drawable.ic_share) {
                        menuOpen = false
                        actions.share(listOf(recording))
                    }
                    MenuItem(R.string.action_delete, R.drawable.ic_delete) {
                        menuOpen = false
                        onDelete()
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = current && !selecting,
            enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) +
                fadeIn(tween(220, delayMillis = 60)),
            exit = shrinkVertically(tween(220, easing = EaseOutSoft)) + fadeOut(tween(120)),
        ) {
            val shown = playback ?: PlaybackUi()
            var dragged by remember { mutableStateOf<Float?>(null) }
            val duration = shown.durationMs.coerceAtLeast(1).toFloat()
            val position = dragged ?: shown.positionMs().toFloat().coerceIn(0f, duration)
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

private enum class Disc { Play, Pause, Overdub, Unchecked, Checked }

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
private fun MenuItem(label: Int, icon: Int, checked: Boolean? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label), fontSize = 16.sp) },
        leadingIcon = {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
        },
        trailingIcon = if (checked == true) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }
        } else {
            null
        },
        onClick = onClick,
        // Read out as a switch, so "on" and "off" are announced.
        modifier = if (checked != null) {
            Modifier.semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
            }
        } else {
            Modifier
        },
    )
}
