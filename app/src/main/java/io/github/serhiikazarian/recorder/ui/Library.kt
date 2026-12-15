package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.SoundTag
import io.github.serhiikazarian.recorder.epochDay

/** The space between rows. */
internal val RowGap = 10.dp

/** How fast a new recording fades into the list. */
private const val ITEM_FADE_IN_MS = 260

/** How softly the other rows slide into their new places (1 = no bounce). */
private const val ITEM_DAMPING = 0.85f

/** How fast a removed recording fades out of the list. */
private const val ITEM_FADE_OUT_MS = 180

/** What kind of row a day label is: the list keeps rows scrolled out of view to use again for the same kind. */
private const val DAY_ROW = "day"

/** What kind of row a recording's card is, so a card scrolling in takes over one that scrolled out. */
private const val CARD_ROW = "card"

/** A set of recordings by id, kept across turning the phone and the app going to the background. */
private val IdsSaver = Saver<Set<Long>, LongArray>(
    save = { it.toLongArray() },
    restore = { it.toSet() },
)

@Composable
internal fun LibraryPane(
    recordings: List<Recording>?,
    playback: PlaybackUi,
    setup: BackgroundStatus,
    actions: RecorderActions,
    arrival: Arrival = remember { Arrival() },
    initialSelection: Set<Long> = emptySet(),
    initialSearch: String? = null,
    initialCategory: SoundTag? = null,
) {
    var dialog by rememberSaveable(stateSaver = ListDialogSaver) { mutableStateOf<ListDialog?>(null) }
    // Long-pressing a recording starts selection mode; it ends when nothing is selected.
    var selected by rememberSaveable(stateSaver = IdsSaver) { mutableStateOf(initialSelection) }
    // A deleted playing recording keeps its open row, so it leaves in one move instead of folding up
    // first. Kept only while still listed (the delete failed); a leaving row must never change.
    var leaving by remember { mutableStateOf(emptyMap<Long, PlaybackUi>()) }
    val filter = rememberListFilter(arrival, initialSearch, initialCategory)
    val list = remember(recordings, filter.choices) { filter.shown(recordings.orEmpty()) }
    // A recording deleted, renamed elsewhere or filtered out leaves the selection; a failed delete frees its row.
    LaunchedEffect(list) {
        if (recordings == null) return@LaunchedEffect
        val ids = list.mapTo(HashSet()) { it.id }
        if (!ids.containsAll(selected)) selected = selected.filterTo(HashSet()) { it in ids }
        if (leaving.keys.any { it in ids }) leaving = leaving.stillLeaving(ids)
    }
    val back = rememberListBack(selected.isNotEmpty(), filter) { selected = emptySet() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val title = rememberTitleSpace(maxWidth, maxHeight)
        RecordingList(
            list = list,
            all = recordings.orEmpty(),
            title = title,
            playback = playback,
            leaving = leaving,
            selected = selected,
            setup = setup,
            actions = actions,
            arrival = arrival,
            filter = filter,
            onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
            onDialog = { dialog = it },
            modifier = back,
        )
        BottomFade(Modifier.align(Alignment.BottomCenter))
        SelectionOverlay(
            selected = selected,
            list = list,
            onSelect = { selected = it },
            onShare = actions.share,
            onDelete = { dialog = ListDialog.Delete(selected) },
            top = { title.left },
        )
    }

    ListDialogs(
        dialog = dialog,
        list = list,
        playback = playback,
        actions = actions,
        onClose = { dialog = null },
        onDeleted = { ids ->
            selected = selected - ids
            playback.id?.takeIf { it in ids }?.let { leaving = leaving + (it to playback.frozen()) }
        },
    )
}

/**
 * Back leaves selection mode ([onEndSelection]) while [selecting], else closes the search, else the categories. The
 * list, drawn with the answered modifier, shrinks a little with the swipe and grows back.
 */
@Composable
private fun rememberListBack(selecting: Boolean, filter: ListFilter, onEndSelection: () -> Unit): Modifier {
    val back = remember { BackPreview(leaves = false) }
    back.Follow(enabled = selecting || filter.search != null || filter.categories) {
        when {
            selecting -> onEndSelection()
            filter.search != null -> filter.search = null
            else -> filter.closeCategories()
        }
    }
    return back.modifier
}

/**
 * The recordings, grouped by day under the [title] and the background banner. A tap on a card plays
 * it, or, while some are [selected], selects it ([onToggle]); its menu opens dialogs ([onDialog]).
 */
@Composable
private fun RecordingList(
    list: List<Recording>,
    all: List<Recording>,
    title: TitleSpace,
    playback: PlaybackUi,
    leaving: Map<Long, PlaybackUi>,
    selected: Set<Long>,
    setup: BackgroundStatus,
    actions: RecorderActions,
    arrival: Arrival,
    filter: ListFilter,
    onToggle: (Long) -> Unit,
    onDialog: (ListDialog) -> Unit,
    modifier: Modifier,
) {
    val selecting = selected.isNotEmpty()
    // An overdub is running: the list stays in view, but nothing in it may touch the backing.
    val locked = playback.overdubId != null
    // Newest first already, so each day's recordings arrive together and in order.
    val days = remember(list) { list.groupBy { epochDay(it.addedAtMs) } }
    val today = rememberToday()
    ShowArrival(arrival, list, title)

    LazyColumn(
        // A tap on empty space, not on a card or button, puts the playing recording away.
        modifier = Modifier
            .fillMaxSize()
            .then(modifier)
            .nestedScroll(rememberEndTick())
            .pointerInput(selecting, locked) {
                if (!selecting && !locked) detectTapGestures { actions.closePlayer() }
            },
        state = title.list,
        contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(RowGap),
        flingBehavior = rememberTitleSnap(title),
    ) {
        item(key = "header") { FadingHeader(hidden = selecting, space = title.height, actions, filter) }
        if (setup.needsAttention) {
            item(key = "background") {
                BackgroundBanner(onClick = actions.openBackgroundSetup, modifier = listItem())
            }
        }
        if (filter.search != null) item(key = "search") { SearchField(filter, listItem()) }
        if (filter.categories) item(key = "categories") { CategoryRow(filter, all, listItem()) }
        filter.emptyNote?.takeIf { list.isEmpty() }?.let { note -> item(key = "empty") { EmptyNote(note, listItem()) } }
        days.entries.forEachIndexed { index, (day, group) ->
            item(key = "day $day", contentType = DAY_ROW) {
                val cover = if (index == 0) ({ arrival.cover }) else ({ 0f })
                DayHeader(day, today, first = index == 0, cover = cover, modifier = listItem())
            }
            items(group, key = { it.id }, contentType = { CARD_ROW }) { recording ->
                val tagged = filter.categories
                ListedRecording(recording, playback, leaving, selected, actions, arrival, onToggle, onDialog, tagged)
            }
        }
    }
}

/**
 * A light tick when the finger drags on past the list's last recording (Serj, 3.04: "a little haptic tick"), once
 * until it lifts. Only the tick: the list's end looks as before. The phone's touch feedback setting rules it.
 */
@Composable
private fun rememberEndTick(): NestedScrollConnection {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        object : NestedScrollConnection {
            var ticked = false

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!ticked && source == NestedScrollSource.UserInput && available.y < 0f) {
                    ticked = true
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
                return Offset.Zero
            }

            // The finger lifts: the next drag past the end ticks again.
            override suspend fun onPreFling(available: Velocity): Velocity {
                ticked = false
                return Velocity.Zero
            }
        }
    }
}

/** One recording's row: dropping in when just saved, swiped to bookmark, its card wired to the list. */
@Composable
private fun LazyItemScope.ListedRecording(
    recording: Recording,
    playback: PlaybackUi,
    leaving: Map<Long, PlaybackUi>,
    selected: Set<Long>,
    actions: RecorderActions,
    arrival: Arrival,
    onToggle: (Long) -> Unit,
    onDialog: (ListDialog) -> Unit,
    /** Whether the card shows its category: only while the categories are open. */
    tagged: Boolean,
) {
    val selecting = selected.isNotEmpty()
    val locked = playback.overdubId != null
    val haptics = LocalHapticFeedback.current
    val drop = rememberDropIn(recording.id, arrival)
    SwipeToBookmark(
        bookmarked = recording.bookmarked,
        enabled = !locked,
        onToggle = { actions.toggleBookmark(recording) },
        modifier = listItem().dropIn(drop),
    ) {
        RecordingCard(
            recording = recording,
            playback = playback.takeIf { it.id == recording.id } ?: leaving[recording.id],
            looping = recording.id in playback.looped,
            tagged = tagged,
            overdub = playback.overdubMs.takeIf { recording.id == playback.overdubId },
            locked = locked,
            actions = actions,
            selection = if (selecting) recording.id in selected else null,
            onToggleSelect = {
                // Long-press already buzzes on its own; a tap in selection mode gets a lighter tick.
                if (selecting) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onToggle(recording.id)
            },
            onRename = { onDialog(ListDialog.Rename(recording.id)) },
            onTrim = {
                // Trim's play, speed and loop are this recording's alone: another one playing is put away first.
                if (playback.id != recording.id) actions.closePlayer()
                onDialog(ListDialog.Trim(recording.id))
            },
            onDelete = { onDialog(ListDialog.Delete(setOf(recording.id))) },
        )
    }
}

/** In place of the list while the menu's filters leave nothing in it: why ([note]). */
@Composable
private fun EmptyNote(note: Int, modifier: Modifier) {
    Text(
        text = stringResource(note),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = BodyType,
        modifier = modifier.padding(horizontal = 30.dp, vertical = 12.dp),
    )
}

/** Cards dissolve into the background above the record button instead of being cut off. */
@Composable
private fun BottomFade(modifier: Modifier) {
    val background = MaterialTheme.colorScheme.background
    Box(
        modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background))),
    )
}

/** Rows held for deleted recordings, less any still [listed]: deleting those failed, so they let go. */
internal fun <T> Map<Long, T>.stillLeaving(listed: Set<Long>): Map<Long, T> = filterKeys { it !in listed }

/** New items fade in, removed ones fade out, the rest slide softly into place. */
private fun LazyItemScope.listItem(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(ITEM_FADE_IN_MS, easing = EaseOutSoft),
    placementSpec = spring(
        dampingRatio = ITEM_DAMPING,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    ),
    fadeOutSpec = tween(ITEM_FADE_OUT_MS),
)
