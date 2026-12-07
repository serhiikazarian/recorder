package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.serhiikazarian.recorder.AudioInput
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.epochDay
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

/** How fast the title fades out under the selection bar and back in. */
private const val HEADER_FADE_MS = 180

/** The space between rows. */
internal val RowGap = 10.dp

/** How far the title's ⋮ sits below the title's middle, to look level with its letters (Serj, 2.11). */
private val HeaderMoreDrop = 4.dp

/** Day labels are drawn above the rows, so a dropping card passes behind the label's cover. */
private const val DAY_LABEL_Z = 1f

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

/** The one dialog the list can have open, by recording id, so it stays open when the phone is turned. */
private sealed interface ListDialog {
    data class Rename(val id: Long) : ListDialog
    data class Trim(val id: Long) : ListDialog
    data class Delete(val ids: Set<Long>) : ListDialog
}

private val DialogSaver = Saver<ListDialog?, LongArray>(
    save = { dialog ->
        when (dialog) {
            null -> null
            is ListDialog.Rename -> longArrayOf(0, dialog.id)
            is ListDialog.Trim -> longArrayOf(1, dialog.id)
            is ListDialog.Delete -> longArrayOf(2) + dialog.ids.toLongArray()
        }
    },
    restore = { saved ->
        when (saved[0]) {
            0L -> ListDialog.Rename(saved[1])
            1L -> ListDialog.Trim(saved[1])
            else -> ListDialog.Delete(saved.drop(1).toSet())
        }
    },
)

@Composable
internal fun LibraryPane(
    recordings: List<Recording>?,
    playback: PlaybackUi,
    setup: BackgroundStatus,
    actions: RecorderActions,
    arrival: Arrival = remember { Arrival() },
    initialSelection: Set<Long> = emptySet(),
) {
    var dialog by rememberSaveable(stateSaver = DialogSaver) { mutableStateOf<ListDialog?>(null) }
    // Long-pressing a recording starts selection mode; it ends when nothing is selected.
    var selected by rememberSaveable(stateSaver = IdsSaver) { mutableStateOf(initialSelection) }
    // A deleted playing recording keeps its open row, so it leaves in one move instead of folding up
    // first. Kept only while still listed (the delete failed); a leaving row must never change.
    var leaving by remember { mutableStateOf(emptyMap<Long, PlaybackUi>()) }
    val filter = rememberBookmarkFilter(arrival)
    val list = remember(recordings, filter.on) { filter.shown(recordings.orEmpty()) }

    // A recording deleted, renamed elsewhere or filtered out leaves the selection; a failed delete frees its row.
    LaunchedEffect(list) {
        if (recordings == null) return@LaunchedEffect
        val ids = list.mapTo(HashSet()) { it.id }
        if (!ids.containsAll(selected)) selected = selected.filterTo(HashSet()) { it in ids }
        if (leaving.keys.any { it in ids }) leaving = leaving.stillLeaving(ids)
    }
    // Back leaves selection mode; the list shrinks a little with the swipe and grows back.
    val selectionBack = remember { BackPreview(leaves = false) }
    selectionBack.Follow(enabled = selected.isNotEmpty()) { selected = emptySet() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val title = rememberTitleSpace(maxWidth, maxHeight)
        RecordingList(
            list = list,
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
            modifier = selectionBack.modifier,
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
 * The recordings, grouped by day under the [title] and the background banner. A tap on a card plays
 * it, or, while some are [selected], selects it ([onToggle]); its menu opens dialogs ([onDialog]).
 */
@Composable
private fun RecordingList(
    list: List<Recording>,
    title: TitleSpace,
    playback: PlaybackUi,
    leaving: Map<Long, PlaybackUi>,
    selected: Set<Long>,
    setup: BackgroundStatus,
    actions: RecorderActions,
    arrival: Arrival,
    filter: BookmarkFilter,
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
        if (filter.on && list.isEmpty()) item(key = "no bookmarks") { NoBookmarks(listItem()) }
        days.entries.forEachIndexed { index, (day, group) ->
            item(key = "day $day", contentType = DAY_ROW) {
                val cover = if (index == 0) ({ arrival.cover }) else ({ 0f })
                DayHeader(day, today, first = index == 0, cover = cover, modifier = listItem())
            }
            items(group, key = { it.id }, contentType = { CARD_ROW }) { recording ->
                ListedRecording(recording, playback, leaving, selected, actions, arrival, onToggle, onDialog)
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

/**
 * The title under its empty [space], fading out while [hidden] under the selection bar instead of
 * peeking out below it.
 */
@Composable
private fun FadingHeader(hidden: Boolean, space: Dp, actions: RecorderActions, filter: BookmarkFilter) {
    val headerAlpha by animateFloatAsState(if (hidden) 0f else 1f, tween(HEADER_FADE_MS), label = "header")
    Header(
        onSetup = actions.openBackgroundSetup,
        onMicrophone = actions.openMicrophone,
        onUpdates = actions.checkForUpdates,
        filter = filter,
        modifier = Modifier.padding(top = space).graphicsLayer { alpha = headerAlpha },
    )
}

/** "Bookmarks only" from the ⋮ menu: while [on], the list shows just the bookmarked recordings. */
@Stable
private class BookmarkFilter(on: Boolean) {
    var on by mutableStateOf(on)

    fun shown(list: List<Recording>) = if (on) list.filter { it.bookmarked } else list
}

/**
 * Kept while the phone turns, not once the app closes, so a fresh start shows everything. A new
 * recording turns it off, so it is seen dropping in.
 */
@Composable
private fun rememberBookmarkFilter(arrival: Arrival): BookmarkFilter {
    val saver = Saver<BookmarkFilter, Boolean>({ it.on }, ::BookmarkFilter)
    val filter = rememberSaveable(saver = saver) { BookmarkFilter(false) }
    LaunchedEffect(arrival.id) { if (arrival.id != null) filter.on = false }
    return filter
}

/** In place of the list while only bookmarks are shown and there are none: how to make one. */
@Composable
private fun NoBookmarks(modifier: Modifier) {
    Text(
        text = stringResource(R.string.bookmarks_empty),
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

/** The open [dialog], if any, about recordings in [list]; nothing if they have gone meanwhile. */
@Composable
private fun ListDialogs(
    dialog: ListDialog?,
    list: List<Recording>,
    playback: PlaybackUi,
    actions: RecorderActions,
    onClose: () -> Unit,
    onDeleted: (Set<Long>) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    when (dialog) {
        null -> Unit
        is ListDialog.Trim -> list.find { it.id == dialog.id }?.let { recording ->
            TrimDialog(recording, playback, actions, onDismiss = onClose)
        }
        is ListDialog.Rename -> list.find { it.id == dialog.id }?.let { recording ->
            RenameDialog(
                initial = recording.name,
                onConfirm = { name ->
                    onClose()
                    if (name != recording.name) actions.rename(recording, name)
                },
                onDismiss = onClose,
            )
        }
        is ListDialog.Delete -> list.filter { it.id in dialog.ids }.takeIf { it.isNotEmpty() }?.let { doomed ->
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
                    onClose()
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) // A light tick as the rows go.
                    onDeleted(doomed.mapTo(HashSet()) { it.id })
                    actions.delete(doomed)
                },
                onDismiss = onClose,
            )
        }
    }
}

/** The wall clock, in ms. Pictures of the screen replace it with a fixed time. */
val LocalClock = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** Today as a day number, looked at again each minute while the screen is in view, so "Today" moves on at midnight. */
@Composable
private fun rememberToday(): Long {
    val clock = LocalClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val today by produceState(epochDay(clock()), clock, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = epochDay(clock())
                delay(60_000)
            }
        }
    }
    return today
}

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

/** A quiet label above each day's recordings: "Today", "Yesterday", "2 December". */
@Composable
private fun DayHeader(day: Long, today: Long, first: Boolean, cover: () -> Float, modifier: Modifier = Modifier) {
    val label = when (day) {
        today -> stringResource(R.string.day_today)
        today - 1 -> stringResource(R.string.day_yesterday)
        else -> formatDay(LocalContext.current, day, today)
    }
    Text(
        text = label,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = NoteType,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .zIndex(DAY_LABEL_Z)
            .fillMaxWidth()
            .arrivalCover(MaterialTheme.colorScheme.background, RowGap, cover)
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

/** ⋮ > Music mode: glows while on. The menu stays open, so the glow is seen at once; the next recording uses it. */
@Composable
private fun MusicModeItem() {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var on by remember { mutableStateOf(AudioInput.music(context)) }
    MenuItem(R.string.music_mode, R.drawable.ic_music, lit = on) {
        on = !on
        haptics.toggle(on)
        AudioInput.setMusic(context, on)
    }
}

@Composable
private fun Header(
    onSetup: () -> Unit,
    onMicrophone: () -> Unit,
    onUpdates: () -> Unit,
    filter: BookmarkFilter,
    modifier: Modifier = Modifier,
) {
    // end = the card's 16 dp inset + its row's 4 dp, so this ⋮ lines up with the cards' ⋮.
    Row(
        modifier.padding(start = 24.dp, end = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            color = MaterialTheme.colorScheme.onSurface,
            style = TitleType,
            modifier = Modifier.weight(1f),
        )
        // The screen-off setup lives here, so it stays reachable after the banner has gone.
        var menuOpen by remember { mutableStateOf(false) }
        var tips by rememberSaveable { mutableStateOf(false) }
        Box {
            MoreButton(onClick = { menuOpen = true }, Modifier.offset(y = HeaderMoreDrop))
            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                MenuItem(R.string.background_title, R.drawable.ic_battery) {
                    menuOpen = false
                    onSetup()
                }
                MenuItem(R.string.mic_title, R.drawable.ic_mic) {
                    menuOpen = false
                    onMicrophone()
                }
                MusicModeItem()
                MenuItem(R.string.action_bookmarked_only, R.drawable.ic_bookmark_menu, checked = filter.on) {
                    menuOpen = false
                    filter.on = !filter.on
                }
                MenuItem(R.string.action_updates, R.drawable.ic_update) {
                    menuOpen = false
                    onUpdates()
                }
                // Stays last (Serj).
                MenuItem(R.string.action_tips, R.drawable.ic_bulb) {
                    menuOpen = false
                    tips = true
                }
            }
        }
        if (tips) TipsCard(onDismiss = { tips = false })
    }
}
