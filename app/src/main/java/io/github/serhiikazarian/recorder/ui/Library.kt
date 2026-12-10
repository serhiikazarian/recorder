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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import io.github.serhiikazarian.recorder.SoundTag
import io.github.serhiikazarian.recorder.Updater
import io.github.serhiikazarian.recorder.epochDay
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

/** Space between the category chips. */
private val ChipGap = 8.dp

/** How wide the soft edge is where the category chips scroll out before the × (Serj: "a little softer"). */
private val ChipFade = 32.dp

/**
 * How far the title's ⋮ and the categories' × stand from the edge: the card's 16 dp inset + its row's 4 dp,
 * so they line up with the cards' ⋮.
 */
private val EndColumn = 20.dp

/** Room inside a category chip around its letters and count. */
private val ChipPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

/** Space between a chip's letters and its count. */
private val ChipCountGap = 6.dp

/** How strongly a chosen chip is filled with the pink (1 = solid). */
private const val CHOSEN_ALPHA = 0.22f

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
    initialSearch: String? = null,
    initialCategory: SoundTag? = null,
) {
    var dialog by rememberSaveable(stateSaver = DialogSaver) { mutableStateOf<ListDialog?>(null) }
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
private fun FadingHeader(hidden: Boolean, space: Dp, actions: RecorderActions, filter: ListFilter) {
    val headerAlpha by animateFloatAsState(if (hidden) 0f else 1f, tween(HEADER_FADE_MS), label = "header")
    Header(
        onSetup = actions.openBackgroundSetup,
        onMicrophone = actions.openMicrophone,
        onUpdates = actions.checkForUpdates,
        filter = filter,
        modifier = Modifier.padding(top = space).graphicsLayer { alpha = headerAlpha },
    )
}

/**
 * What the list shows, from the ⋮ menu: only the bookmarked recordings while [bookmarks] is on, only those with
 * [search]'s words in their name while it is open (not null), and only those that sound like [category] while
 * [categories] is open and one is chosen. What each sounds like shows on its card only while [categories] is open.
 */
@Stable
private class ListFilter(bookmarks: Boolean, search: String?, categories: Boolean, category: SoundTag?) {
    var bookmarks by mutableStateOf(bookmarks)
    var search by mutableStateOf(search)
    var categories by mutableStateOf(categories)
    var category by mutableStateOf(category)

    /** Search was just chosen in the menu: its field takes the keyboard once. */
    var typing by mutableStateOf(false)

    /** Why an empty list is empty, said in its place; nothing when there are no recordings at all. */
    val emptyNote: Int?
        get() = when {
            !search.isNullOrBlank() || category != null -> R.string.search_empty
            bookmarks -> R.string.bookmarks_empty
            else -> null
        }

    /** Everything [shown] goes by. */
    val choices get() = listOf(bookmarks, search, categories, category)

    fun shown(list: List<Recording>): List<Recording> {
        val words = search.orEmpty().trim()
        val tagged = if (categories) list else list.map { it.copy(heard = null) }
        if (!bookmarks && words.isEmpty() && category == null) return tagged
        return tagged.filter {
            (it.bookmarked || !bookmarks) &&
                it.name.contains(words, ignoreCase = true) &&
                (category == null || it.heard == category)
        }
    }

    fun openSearch() {
        search = search ?: ""
        typing = true
    }

    fun closeCategories() {
        categories = false
        category = null
    }
}

/**
 * Kept while the phone turns, not once the app closes, so a fresh start shows everything. A new recording turns
 * both off, so it is seen dropping in.
 */
@Composable
private fun rememberListFilter(arrival: Arrival, search: String?, category: SoundTag?): ListFilter {
    val saver = listSaver<ListFilter, Any?>({ listOf(it.bookmarks, it.search, it.categories, it.category?.name) }) {
        ListFilter(it[0] as Boolean, it[1] as String?, it[2] as Boolean, (it[3] as String?)?.let(SoundTag::valueOf))
    }
    val filter = rememberSaveable(saver = saver) { ListFilter(false, search, categories = category != null, category) }
    LaunchedEffect(arrival.id) {
        if (arrival.id == null) return@LaunchedEffect
        filter.bookmarks = false
        filter.search = null
        filter.closeCategories()
    }
    return filter
}

/**
 * ⋮ > Categories: a row above the list of what the recordings sound like ([SoundTag]), each with how many there are.
 * A tap shows only those, a second tap all again; × closes the row and the whole list is back.
 */
@Composable
private fun CategoryRow(filter: ListFilter, all: List<Recording>, modifier: Modifier) {
    val counts = remember(all) { all.mapNotNull { it.heard }.groupingBy { it }.eachCount() }
    // A chosen category whose last recording is gone (deleted) is let go, so the whole list is back.
    LaunchedEffect(counts) { if (all.isNotEmpty() && filter.category !in counts) filter.category = null }
    Row(modifier.padding(start = CardInset).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val scroll = rememberScrollState()
        Row(
            Modifier.weight(1f).fadeEnd(scroll.canScrollForward).horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(ChipGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (counts.isEmpty()) {
                Text(stringResource(R.string.categories_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SoundTag.entries.filter { it in counts }.forEach { tag ->
                CategoryChip(tag, counts.getValue(tag), chosen = filter.category == tag) {
                    filter.category = tag.takeIf { filter.category != tag }
                }
            }
        }
        IconButton(onClick = filter::closeCategories, Modifier.padding(end = EndColumn)) {
            Icon(
                painterResource(R.drawable.ic_close),
                stringResource(R.string.action_close_categories),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Chips cut off at the end dissolve over [ChipFade] instead of a hard edge, while there are more to scroll to. */
private fun Modifier.fadeEnd(more: Boolean) = if (!more) {
    this
} else {
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val start = size.width - ChipFade.toPx()
        val fade = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), start, size.width)
        drawRect(fade, blendMode = BlendMode.DstIn)
    }
}

/** A category's name on its chip: a whole word (Serj: "full words ... з маленьких літер"), an overdub's овердаб. */
private val SoundTag.word: Int
    get() = when (this) {
        SoundTag.VOICE -> R.string.category_voice
        SoundTag.MUSIC -> R.string.category_music
        SoundTag.NOISE -> R.string.category_noise
        SoundTag.SILENCE -> R.string.category_silence
        SoundTag.OVERDUB -> R.string.category_overdub
    }

/** One category: its [word], pink (an overdub's cyan), and how many recordings are in it, lit while [chosen]. */
@Composable
private fun CategoryChip(tag: SoundTag, count: Int, chosen: Boolean, onClick: () -> Unit) {
    val color = tag.color
    val fill = if (chosen) color.copy(alpha = CHOSEN_ALPHA) else MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        Modifier
            .clip(CircleShape)
            .background(fill)
            .toggleable(value = chosen, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(ChipPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(tag.word), color = color, style = BodyType.copy(fontWeight = FontWeight.Medium))
        Text(
            text = count.toString(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = SmallType,
            modifier = Modifier.padding(start = ChipCountGap),
        )
    }
}

/**
 * ⋮ > Search: a field above the list that narrows it to the names holding what is typed. The keyboard's search key
 * puts the keyboard away; × closes the search and the whole list is back.
 */
@Composable
private fun SearchField(filter: ListFilter, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(filter.typing) {
        if (filter.typing) focus.requestFocus()
        filter.typing = false
    }
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = filter.search.orEmpty(),
        onValueChange = { filter.search = it },
        modifier = modifier
            .padding(horizontal = CardInset)
            .fillMaxWidth()
            .focusRequester(focus),
        textStyle = BodyType,
        placeholder = { Text(stringResource(R.string.action_search), style = BodyType) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            IconButton(
                onClick = {
                    keyboard?.hide()
                    filter.search = null
                },
            ) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close_search))
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = fill,
            unfocusedContainerColor = fill,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = MaterialTheme.colorScheme.onSurface,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    )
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
    filter: ListFilter,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.padding(start = 24.dp, end = EndColumn, bottom = 10.dp),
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
                // Stays first (Serj).
                MenuItem(R.string.action_search, R.drawable.ic_search) {
                    menuOpen = false
                    filter.openSearch()
                }
                MenuItem(R.string.action_categories, R.drawable.ic_category, checked = filter.categories) {
                    menuOpen = false
                    if (filter.categories) filter.closeCategories() else filter.categories = true
                }
                MenuItem(R.string.background_title, R.drawable.ic_battery) {
                    menuOpen = false
                    onSetup()
                }
                MenuItem(R.string.mic_title, R.drawable.ic_mic) {
                    menuOpen = false
                    onMicrophone()
                }
                MusicModeItem()
                MenuItem(R.string.action_bookmarked_only, R.drawable.ic_bookmark_menu, checked = filter.bookmarks) {
                    menuOpen = false
                    filter.bookmarks = !filter.bookmarks
                }
                if (Updater.ENABLED) {
                    MenuItem(R.string.action_updates, R.drawable.ic_update) {
                        menuOpen = false
                        onUpdates()
                    }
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
