package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock

/** The space on each side of a card, and of the search field above them. */
internal val CardInset = 16.dp

/**
 * How far the title's ⋮ and the categories' × stand from the edge: the card's 16 dp inset + its row's 4 dp,
 * so they line up with the cards' ⋮.
 */
internal val EndColumn = CardInset + 4.dp

/** How fast a card changes shade as it is selected. */
private const val CARD_SHADE_MS = 200

/** How springy a selected card settles in (1 = no bounce). */
private const val CARD_PRESS_DAMPING = 0.6f

/** How briskly a selected card settles in. */
private const val CARD_PRESS_STIFFNESS = 600f

/** How wide the soft fade is at the end of a sliding name too long to fit, and of the category chips (Serj: "a little softer"). */
private val EndFade = 32.dp

/** How far from the play disc's middle the shade of a press on it reaches: just past its edge, short of the card's. */
private val PressReach = 36.dp

/** How fast the card's menu button fades. */
private const val MENU_FADE_MS = 160

/**
 * One recording in the list: a play disc, its name and length, and a ⋮ menu. The current
 * recording unfolds a seek bar below. In selection mode the disc becomes a check box.
 * While [locked] (an overdub is running) nothing on it reacts, so no tap can disturb the backing.
 */
@Composable
internal fun RecordingCard(
    recording: Recording,
    playback: PlaybackUi?,
    looping: Boolean,
    /** Whether its sound's category shows beside its length. */
    tagged: Boolean,
    /** While a new recording is made over this one, the time it has captured; null otherwise. */
    overdub: (() -> Long)?,
    locked: Boolean,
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
    val playing = playback?.playing == true
    val shade = MaterialTheme.colorScheme.onSurface
    val onPlay: () -> Unit = { actions.togglePlay(recording) }

    CardSurface(
        checked = checked,
        modifier = modifier,
        interaction = cardTaps(
            selection = selection,
            playing = playing,
            locked = locked,
            look = PlainRipple(shade),
            onPlay = onPlay,
            onToggleSelect = onToggleSelect,
        ),
    ) {
        // The same taps again on the play disc, which takes its own presses to show them as a ring round itself.
        // To a screen reader the card stays one thing.
        val discTaps = cardTaps(
            selection = selection,
            playing = playing,
            locked = locked,
            look = PlainRipple(shade, PressReach),
            onPlay = onPlay,
            onToggleSelect = onToggleSelect,
        )
        CardHeader(
            recording = recording,
            playback = playback,
            looping = looping,
            tagged = tagged,
            overdub = overdub,
            locked = locked,
            selection = selection,
            discTaps = Modifier.clearAndSetSemantics { }.then(discTaps),
            actions = actions,
            onRename = onRename,
            onTrim = onTrim,
            onDelete = onDelete,
        )
        PlaybackRow(recording, playback, visible = playback != null && !selecting, locked = locked, actions = actions)
    }
}

/**
 * A card's taps: in selection mode a tap ticks it, otherwise it plays or pauses with a toggle's tick. A long press
 * selects it; on a card already selected it leaves it selected. A press shows as [look].
 */
@Composable
private fun cardTaps(
    selection: Boolean?,
    playing: Boolean,
    locked: Boolean,
    look: PlainRipple,
    onPlay: () -> Unit,
    onToggleSelect: () -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val selecting = selection != null
    return Modifier
        .semantics { if (selecting) selected = selection == true }
        .combinedClickable(
            interactionSource = null,
            indication = look,
            enabled = !locked,
            onClickLabel = when {
                selecting -> null
                playing -> stringResource(R.string.action_pause)
                else -> stringResource(R.string.action_play)
            },
            onLongClickLabel = stringResource(R.string.action_select),
            role = if (selecting) Role.Checkbox else null,
            onLongClick = { if (selection != true) onToggleSelect() },
            onClick = {
                if (!selecting) haptics.toggle(on = !playing)
                if (selecting) onToggleSelect() else onPlay()
            },
        )
}

/**
 * The card's rounded surface around [content], with [interaction] for its taps. A [checked] card
 * lifts to a lighter shade and settles in a touch, like a key pressed down.
 */
@Composable
private fun CardSurface(
    checked: Boolean,
    modifier: Modifier,
    interaction: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardColor by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
        tween(CARD_SHADE_MS),
        label = "card",
    )
    val cardScale by animateFloatAsState(
        if (checked) 0.97f else 1f,
        spring(dampingRatio = CARD_PRESS_DAMPING, stiffness = CARD_PRESS_STIFFNESS),
        label = "cardScale",
    )

    Column(
        modifier
            .padding(horizontal = CardInset)
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .clip(RoundedCornerShape(28.dp))
            .drawBehind { drawRect(cardColor) }
            .then(interaction),
        content = content,
    )
}

/** The card's top line: the play disc (a check box in selection mode), the name and length, and the ⋮ menu. */
@Composable
private fun CardHeader(
    recording: Recording,
    playback: PlaybackUi?,
    looping: Boolean,
    tagged: Boolean,
    overdub: (() -> Long)?,
    locked: Boolean,
    selection: Boolean?,
    discTaps: Modifier,
    actions: RecorderActions,
    onRename: () -> Unit,
    onTrim: () -> Unit,
    onDelete: () -> Unit,
) {
    val selecting = selection != null
    val checked = selection == true
    val current = playback != null
    val playing = playback?.playing == true
    val overdubbing = overdub != null

    Row(
        Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayDisc(
            disc = when {
                selecting && checked -> Disc.Checked
                selecting -> Disc.Unchecked
                overdubbing -> Disc.Overdub
                else -> Disc.PlayPause
            },
            playing = playing,
            lit = if (selecting) checked else current || overdubbing,
            fill = rememberBackingFill(overdub, recording.durationMs, looping),
            taps = discTaps,
        )
        Spacer(Modifier.width(14.dp))
        CardTitle(
            recording = recording,
            looping = looping,
            tagged = tagged,
            marquee = current && !selecting,
            loopEnabled = !selecting && !locked,
            onLoopOff = { actions.toggleLoop(recording) },
            modifier = Modifier.weight(1f),
        )
        CardMenu(
            recording = recording,
            looping = looping,
            // Steps aside in selection mode, where the bar at the top takes over; dims while locked.
            alpha = when {
                selecting -> 0f
                locked -> 0.38f
                else -> 1f
            },
            enabled = !selecting && !locked,
            actions = actions,
            onRename = onRename,
            onTrim = onTrim,
            onDelete = onDelete,
        )
    }
}

/** The recording's name, with the loop sign beside it while [looping], over its length. */
@Composable
private fun CardTitle(
    recording: Recording,
    looping: Boolean,
    tagged: Boolean,
    marquee: Boolean,
    loopEnabled: Boolean,
    onLoopOff: () -> Unit,
    modifier: Modifier,
) {
    // The name's whole width, which the sliding name may be wider than its room.
    var fullWidth by remember { mutableIntStateOf(0) }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = recording.name,
                color = MaterialTheme.colorScheme.onSurface,
                style = NameType,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { fullWidth = it.size.width },
                // A name too long to fit slides past once when its recording starts playing.
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(if (marquee) Modifier.fadeEnd { fullWidth > size.width }.basicMarquee(1) else Modifier),
            )
            BookmarkMark(recording.bookmarked)
            // Stays beside the name while the recording repeats; tapping it turns that off.
            // It pops in place rather than sliding open: a widening icon would squeeze a long
            // name frame by frame, and its "…" would flicker as it re-trimmed.
            AnimatedVisibility(
                visible = looping,
                enter = iconPopIn(),
                exit = iconPopOut(),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_repeat),
                    contentDescription = stringResource(R.string.action_loop_off),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .clip(CircleShape)
                        .clickable(enabled = loopEnabled, role = Role.Button, onClick = onLoopOff)
                        .padding(4.dp)
                        .size(18.dp),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Row {
            Text(
                text = formatClock(recording.durationMs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = NoteType,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            )
            val baseline = Modifier.alignByBaseline()
            if (recording.wav) Mark(R.string.wav_mark, LoudOrange, baseline)
            recording.heard?.takeIf { tagged }?.let { Mark(it.mark, it.color, baseline) }
        }
    }
}

/**
 * Fades the end of what is cut off (a sliding name, chips with more to scroll to) softly over [EndFade]
 * while [cut], instead of a hard edge.
 */
internal fun Modifier.fadeEnd(cut: DrawScope.() -> Boolean): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (!cut()) return@drawWithContent
        // A mask, not a colour on screen: it keeps the content as it is, then thins it out to nothing.
        val fade = Brush.horizontalGradient(
            listOf(Color.Black, Color.Transparent),
            startX = size.width - EndFade.toPx(),
            endX = size.width,
        )
        drawRect(fade, blendMode = BlendMode.DstIn)
    }

/** The card's ⋮ and the menu it opens. */
@Composable
private fun CardMenu(
    recording: Recording,
    looping: Boolean,
    alpha: Float,
    enabled: Boolean,
    actions: RecorderActions,
    onRename: () -> Unit,
    onTrim: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val shownAlpha by animateFloatAsState(alpha, tween(MENU_FADE_MS), label = "menu")

    // Each item closes the menu before it acts.
    fun closing(action: () -> Unit): () -> Unit = {
        open = false
        action()
    }
    Box(Modifier.graphicsLayer { this.alpha = shownAlpha }) {
        MoreButton(onClick = { open = true }, enabled = enabled)
        AppMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            val loop = closing { actions.toggleLoop(recording) }
            MenuItem(R.string.action_loop, R.drawable.ic_repeat, checked = looping, onClick = loop)
            MenuItem(R.string.action_overdub, R.drawable.ic_mic, onClick = closing { actions.overdub(recording) })
            // Without a known length the handles would have nothing to measure against.
            if (recording.durationMs > 0) MenuItem(R.string.action_trim, R.drawable.ic_cut, onClick = closing(onTrim))
            MenuItem(R.string.action_rename, R.drawable.ic_edit, onClick = closing(onRename))
            MenuItem(R.string.action_copy, R.drawable.ic_copy, onClick = closing { actions.copy(recording) })
            MenuItem(R.string.action_share, R.drawable.ic_share, onClick = closing { actions.share(listOf(recording)) })
            MenuItem(R.string.action_delete, R.drawable.ic_delete, onClick = closing(onDelete))
        }
    }
}
