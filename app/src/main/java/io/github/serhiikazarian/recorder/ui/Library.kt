package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.epochDay
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How fast the title fades out under the selection bar and back in. */
private const val HEADER_FADE_MS = 180

/** How softly the selection bar springs down into place (1 = no bounce). */
private const val BAR_DAMPING = 0.85f

/** How briskly the selection bar springs down into place. */
private const val BAR_STIFFNESS = 420f

/** How fast the selection bar fades in and out. */
private const val BAR_FADE_MS = 160

/** How fast the selection bar slides away. */
private const val BAR_SLIDE_OUT_MS = 200

/** The space between rows. */
private val ROW_GAP = 10.dp

/** How far the day label's cover reaches into the new card's place, so its fade is long and soft. */
private val COVER_MIST_BELOW = 28.dp

/** How fast the day label's cover fades away at the end of the drop. */
private const val COVER_OUT_MS = 260

/**
 * How thick the cover's mist is, from the bottom of the day label (0) to where it ends (1):
 * solid at the top, clear at the bottom, on a smooth S-curve so there is no visible edge at either end.
 */
private val SAFE_ZONE_MIST = listOf(
    0f to 1f,
    0.2f to 0.9f,
    0.4f to 0.65f,
    0.6f to 0.35f,
    0.8f to 0.1f,
    1f to 0f,
)

/** Day labels are drawn above the rows, so a dropping card passes behind the label's cover. */
private const val DAY_LABEL_Z = 1f

/** How fast a new recording fades into the list. */
private const val ITEM_FADE_IN_MS = 260

/** How softly the other rows slide into their new places (1 = no bounce). */
private const val ITEM_DAMPING = 0.85f

/** How fast a removed recording fades out of the list. */
private const val ITEM_FADE_OUT_MS = 180

/** How long a just-saved recording waits, so the list has faded in before it drops into place. */
private const val ARRIVE_DELAY_MS = 120L

/** How far above its place a just-saved recording starts its drop: no higher than its day label's cover. */
private val ARRIVE_DROP = 34.dp

/** How long a just-saved recording takes to fall into its place. */
private const val ARRIVE_FALL_MS = 300

/** How long its first, bigger bounce lasts, up and back down. */
private const val ARRIVE_BOUNCE_MS = 220

/** How long its second bounce lasts: quicker than the first, so the rhythm is uneven like a real drop. */
private const val ARRIVE_REBOUND_MS = 110

/** How high the first bounce goes, as a share of the drop (0.2 of 34 dp is about 7 dp). */
private const val ARRIVE_BOUNCE_HEIGHT = 0.2f

/** How high the second bounce goes, as a share of the drop. */
private const val ARRIVE_REBOUND_HEIGHT = 0.05f

/** How far it tilts while falling, in degrees; each bounce rocks it the other way, a little less. */
private const val ARRIVE_TILT_DEG = 2f

/** How far it rocks back at the first touchdown, as a share of [ARRIVE_TILT_DEG]. */
private const val ARRIVE_ROCK_FIRST = 0.6f

/** How far it rocks the other way at the second touchdown, as a share of [ARRIVE_TILT_DEG]. */
private const val ARRIVE_ROCK_SECOND = 0.3f

/** How far down it is fully opaque, as a share of the drop, so the bounces never dim it. */
private const val ARRIVE_OPAQUE_AT = 0.35f

/** How fast the selected count rolls in and fades in. */
private const val ROLL_MS = 200

/** How fast the old selected count rolls away. */
private const val ROLL_OUT_MS = 160

/** How fast the old selected count fades out. */
private const val ROLL_FADE_OUT_MS = 120

/** How fast the select-all button lights up and dims. */
private const val SELECT_ALL_LIGHT_MS = 200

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

/** The recording just saved, which drops into the list once; null when there is none. */
@Stable
internal class Arrival {
    var id by mutableStateOf<Long?>(null)

    /** How strongly the top day label covers the card dropping under it: 1 while it drops, 0 otherwise. */
    var cover by mutableFloatStateOf(0f)
}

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
    val selecting = selected.isNotEmpty()
    val list = recordings.orEmpty()
    val haptics = LocalHapticFeedback.current

    // A recording deleted or renamed elsewhere leaves the selection; a failed delete frees its row.
    LaunchedEffect(recordings) {
        if (recordings == null) return@LaunchedEffect
        val ids = recordings.mapTo(HashSet()) { it.id }
        if (!ids.containsAll(selected)) selected = selected.filterTo(HashSet()) { it in ids }
        if (leaving.keys.any { it in ids }) leaving = leaving.stillLeaving(ids)
    }
    // Back leaves selection mode; the list shrinks a little with the swipe and grows back.
    val selectionBack = remember { BackPreview(leaves = false) }
    selectionBack.Follow(enabled = selecting) { selected = emptySet() }

    Box(Modifier.fillMaxSize()) {
        RecordingList(
            list = list,
            playback = playback,
            leaving = leaving,
            selected = selected,
            setup = setup,
            actions = actions,
            arrival = arrival,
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
        )
    }

    dialog?.let { open ->
        ListDialogs(
            dialog = open,
            list = list,
            playback = playback,
            actions = actions,
            onClose = { dialog = null },
            onDeleted = { ids ->
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) // A light tick as the rows go.
                selected = selected - ids
                playback.id?.takeIf { it in ids }?.let { leaving = leaving + (it to playback.frozen()) }
            },
        )
    }
}

/**
 * The recordings, grouped by day under the title and the background banner. A tap on a card plays
 * it, or, while some are [selected], selects it ([onToggle]); its menu opens dialogs ([onDialog]).
 */
@Composable
private fun RecordingList(
    list: List<Recording>,
    playback: PlaybackUi,
    leaving: Map<Long, PlaybackUi>,
    selected: Set<Long>,
    setup: BackgroundStatus,
    actions: RecorderActions,
    arrival: Arrival,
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

    LazyColumn(
        // A tap on empty space, not on a card or button, puts the playing recording away.
        modifier = Modifier
            .fillMaxSize()
            .then(modifier)
            .pointerInput(selecting, locked) {
                if (!selecting && !locked) detectTapGestures { actions.closePlayer() }
            },
        contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        item(key = "header") { FadingHeader(hidden = selecting, actions = actions) }
        if (setup.needsAttention) {
            item(key = "background") {
                BackgroundBanner(status = setup, onClick = actions.openBackgroundSetup, modifier = listItem())
            }
        }
        days.entries.forEachIndexed { index, (day, group) ->
            item(key = "day $day") {
                val cover = if (index == 0) ({ arrival.cover }) else ({ 0f })
                DayHeader(day, today, first = index == 0, cover = cover, modifier = listItem())
            }
            items(group, key = { it.id }) { recording ->
                ListedRecording(recording, playback, leaving, selected, actions, arrival, onToggle, onDialog)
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
    val drop = rememberDropIn(recording.id == arrival.id, arrival)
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
            overdubbing = recording.id == playback.overdubId,
            locked = locked,
            actions = actions,
            selection = if (selecting) recording.id in selected else null,
            onToggleSelect = {
                // Long-press already buzzes on its own; a tap in selection mode gets a lighter tick.
                if (selecting) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onToggle(recording.id)
            },
            onRename = { onDialog(ListDialog.Rename(recording.id)) },
            onTrim = { onDialog(ListDialog.Trim(recording.id)) },
            onDelete = { onDialog(ListDialog.Delete(setOf(recording.id))) },
        )
    }
}

/** The title, fading out while [hidden] under the selection bar instead of peeking out below it. */
@Composable
private fun FadingHeader(hidden: Boolean, actions: RecorderActions) {
    val headerAlpha by animateFloatAsState(if (hidden) 0f else 1f, tween(HEADER_FADE_MS), label = "header")
    Header(
        onSetup = actions.openBackgroundSetup,
        onUpdates = actions.checkForUpdates,
        modifier = Modifier.graphicsLayer { alpha = headerAlpha },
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

/**
 * The selection bar, sliding down over the title, so the cards never jump when selection starts.
 * Shown while anything is [selected].
 */
@Composable
private fun SelectionOverlay(
    selected: Set<Long>,
    list: List<Recording>,
    onSelect: (Set<Long>) -> Unit,
    onShare: (List<Recording>) -> Unit,
    onDelete: () -> Unit,
) {
    val selecting = selected.isNotEmpty()
    // The count is remembered so the bar does not read "0 selected" while it slides away.
    val lastCount = remember { IntArray(1) { 1 } }
    if (selecting) lastCount[0] = selected.size
    AnimatedVisibility(
        visible = selecting,
        enter = slideInVertically(spring(BAR_DAMPING, BAR_STIFFNESS)) { -it } + fadeIn(tween(BAR_FADE_MS)),
        exit = slideOutVertically(tween(BAR_SLIDE_OUT_MS, easing = EaseOutSoft)) { -it } + fadeOut(tween(BAR_FADE_MS)),
    ) {
        val allSelected = list.isNotEmpty() && selected.size >= list.size
        SelectionBar(
            count = lastCount[0],
            allSelected = allSelected,
            onClose = { onSelect(emptySet()) },
            onSelectAll = { onSelect(if (allSelected) emptySet() else list.mapTo(HashSet()) { it.id }) },
            onShare = { onShare(list.filter { it.id in selected }) },
            onDelete = onDelete,
        )
    }
}

/** Rows held for deleted recordings, less any still [listed]: deleting those failed, so they let go. */
internal fun <T> Map<Long, T>.stillLeaving(listed: Set<Long>): Map<Long, T> = filterKeys { it !in listed }

/** The open [dialog], about recordings in [list]; nothing if they have gone meanwhile. */
@Composable
private fun ListDialogs(
    dialog: ListDialog,
    list: List<Recording>,
    playback: PlaybackUi,
    actions: RecorderActions,
    onClose: () -> Unit,
    onDeleted: (Set<Long>) -> Unit,
) {
    when (dialog) {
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

/** A card's drop into the list: how far it has come (0 to 1, dipping under 1 as it bounces), and its tilt. */
private class DropIn(arriving: Boolean) {
    val progress = Animatable(if (arriving) 0f else 1f)
    val tilt = Animatable(if (arriving) -ARRIVE_TILT_DEG else 0f)

    /** Set when it starts to fall; until then its row takes no room, so the rows under it stay put. */
    var started = !arriving

    /** Set once it first reaches its place; from then on its row keeps its full height through the bounces. */
    var landed = !arriving
}

/**
 * The just-saved recording falls into place, bounces twice unevenly and rocks a little as it lands;
 * every other card stays put. The label above covers it while it drops. With less motion asked for, it is
 * simply there.
 */
@Composable
private fun rememberDropIn(arriving: Boolean, arrival: Arrival): DropIn {
    val drop = remember { DropIn(arriving) }
    val still = reduceMotion()
    LaunchedEffect(arriving) {
        if (!arriving) return@LaunchedEffect
        try {
            if (still) {
                drop.progress.snapTo(1f)
                drop.tilt.snapTo(0f)
            } else {
                drop.progress.snapTo(0f)
                drop.tilt.snapTo(-ARRIVE_TILT_DEG)
                delay(ARRIVE_DELAY_MS)
                // The card is still invisible here, so the cover can appear at once.
                arrival.cover = 1f
                drop.started = true
                coroutineScope {
                    launch { drop.progress.animateTo(1f, fallAndBounce()) }
                    launch { drop.tilt.animateTo(0f, rock()) }
                    launch {
                        // The cover starts to lift as the second, small bounce begins, not after it.
                        delay((ARRIVE_FALL_MS + ARRIVE_BOUNCE_MS).toLong())
                        animate(1f, 0f, animationSpec = tween(COVER_OUT_MS, easing = EaseInOutSoft)) { value, _ ->
                            arrival.cover = value
                        }
                    }
                }
            }
        } finally {
            arrival.cover = 0f
            arrival.id = null
        }
    }
    return drop
}

/** Falls faster and faster, lands, then bounces up twice, the second time lower and quicker. */
private fun fallAndBounce() = keyframes {
    val landed = ARRIVE_FALL_MS
    val bounced = landed + ARRIVE_BOUNCE_MS
    durationMillis = bounced + ARRIVE_REBOUND_MS
    0f at 0 using EaseInFall
    1f at landed using EaseOutSoft
    1f - ARRIVE_BOUNCE_HEIGHT at landed + ARRIVE_BOUNCE_MS / 2 using EaseInFall
    1f at bounced using EaseOutSoft
    1f - ARRIVE_REBOUND_HEIGHT at bounced + ARRIVE_REBOUND_MS / 2 using EaseInFall
}

/** Tilted while falling, then rocking the other way at each touchdown, a little less each time. */
private fun rock() = keyframes {
    val landed = ARRIVE_FALL_MS
    durationMillis = landed + ARRIVE_BOUNCE_MS + ARRIVE_REBOUND_MS
    -ARRIVE_TILT_DEG at 0 using EaseInOutSoft
    ARRIVE_TILT_DEG * ARRIVE_ROCK_FIRST at landed using EaseInOutSoft
    -ARRIVE_TILT_DEG * ARRIVE_ROCK_SECOND at landed + ARRIVE_BOUNCE_MS using EaseInOutSoft
}

/**
 * Draws the card where its [drop] has reached: above its place, tilted, fading in on the way down.
 * It passes behind the day label's cover above it, which hides it until it comes out from under it.
 * Until it starts to fall its row takes no room; then, until it lands, the row is only as tall as the part
 * of the card below its place's top, so the falling card pushes the rows under it down instead of leaving
 * an empty space for it.
 */
private fun Modifier.dropIn(drop: DropIn): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val p = drop.progress.value
    if (p >= 1f) drop.landed = true
    val above = if (drop.landed) 0f else (1f - p) * ARRIVE_DROP.toPx()
    val height = if (drop.started) (placeable.height - above).roundToInt().coerceAtLeast(0) else 0
    layout(placeable.width, height) { placeable.place(0, 0) }
}.graphicsLayer {
    val p = drop.progress.value
    translationY = -(1f - p) * ARRIVE_DROP.toPx()
    rotationZ = drop.tilt.value
    alpha = (p / ARRIVE_OPAQUE_AT).coerceIn(0f, 1f)
}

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
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .zIndex(DAY_LABEL_Z)
            .fillMaxWidth()
            .cover(MaterialTheme.colorScheme.background, cover)
            .padding(start = 30.dp, end = 30.dp, top = if (first) 0.dp else 12.dp)
            .semantics { heading() },
    )
}

/**
 * While a new card drops in under this label, a cover of the [background]: solid from the row gap above
 * the label down to its bottom, so the card is hidden while it is up there, then a long soft mist that
 * reaches into the card's place. [strength] is 0 the rest of the time, so a still list shows nothing,
 * and it fades to 0 after the card lands, so the mist lifts gently instead of switching off.
 */
private fun Modifier.cover(background: Color, strength: () -> Float): Modifier = drawBehind {
    val a = strength()
    if (a <= 0f) return@drawBehind
    val top = -(ROW_GAP.toPx() - 1f) // Stops one pixel short of the row above, so it is never touched.
    val bottom = size.height + (ROW_GAP + COVER_MIST_BELOW).toPx()
    val solidUntil = (size.height - top) / (bottom - top)
    val stops = SAFE_ZONE_MIST.map { (at, thickness) ->
        solidUntil + at * (1f - solidUntil) to background.copy(alpha = thickness * a)
    }
    drawRect(
        brush = Brush.verticalGradient(*stops.toTypedArray(), startY = top, endY = bottom),
        topLeft = Offset(0f, top),
        size = Size(size.width, bottom - top),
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
                    val enter = slideInVertically(tween(ROLL_MS, easing = EaseOutSoft)) { if (up) it / 2 else -it / 2 }
                    val exit = slideOutVertically(tween(ROLL_OUT_MS)) { if (up) -it / 2 else it / 2 }
                    (enter + fadeIn(tween(ROLL_MS))).togetherWith(exit + fadeOut(tween(ROLL_FADE_OUT_MS)))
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
                tween(SELECT_ALL_LIGHT_MS),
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
