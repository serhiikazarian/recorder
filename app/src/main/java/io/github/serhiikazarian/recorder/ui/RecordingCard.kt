package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.backingShare
import io.github.serhiikazarian.recorder.formatClock
import kotlinx.coroutines.delay

/** The space on each side of a card. */
private val CardInset = 16.dp

/** How fast a card changes shade as it is selected. */
private const val CARD_SHADE_MS = 200

/** How springy a selected card settles in (1 = no bounce). */
private const val CARD_PRESS_DAMPING = 0.6f

/** How briskly a selected card settles in. */
private const val CARD_PRESS_STIFFNESS = 600f

/** How fast a small icon (loop, play disc) fades in as it pops up. */
private const val ICON_IN_MS = 160

/** How long the play disc's new icon waits before it fades in. */
private const val ICON_IN_DELAY_MS = 40

/** How springy a small icon pops up (1 = no bounce). */
private const val ICON_DAMPING = 0.6f

/** How briskly a small icon pops up. */
private const val ICON_STIFFNESS = 600f

/** How fast a small icon fades and shrinks away. */
private const val ICON_OUT_MS = 100

/** How small a small icon is as it pops up, and as it shrinks away. */
private const val ICON_POP_SCALE = 0.6f

/** How bouncy a new bookmark is as it drops in beside the name (1 = no bounce). */
private const val BOOKMARK_DAMPING = 0.4f

/** How briskly a new bookmark drops in. */
private const val BOOKMARK_STIFFNESS = 500f

/** How small a new bookmark starts, before it grows to full size. */
private const val BOOKMARK_START_SCALE = 0.4f

/** How long a removed bookmark takes to fade away, growing as it goes. */
private const val BOOKMARK_OUT_MS = 1_000

/** How big a removed bookmark grows by the time it has faded away. */
private const val BOOKMARK_OUT_SCALE = 1.3f

/** How quickly a removed bookmark turns see-through, so it reads as going away from the start. */
private const val BOOKMARK_GHOST_MS = 120

/** How see-through it turns at once, before fading out the rest of the way (1 = opaque). */
private const val BOOKMARK_GHOST_ALPHA = 0.3f

/** The space between a WAV recording's length and its "wav". */
private val WavGap = 8.dp

/** How far the "wav" mark's faint glow spreads. */
private val WavGlow = 6.dp

/** How strong the "wav" mark's glow is (1 = its full orange). */
private const val WAV_GLOW_ALPHA = 0.55f

/** How wide the soft fade is at the end of a sliding name too long to fit. */
private val TitleFade = 32.dp

/** How fast the play disc turns red and back. */
private const val DISC_LIGHT_MS = 280

/** How far the play disc shrinks in the middle of its change between play and pause (0.08 = by 8%). */
private const val DISC_DIP = 0.08f

/** The play disc's width and height. */
private val DiscSize = 52.dp

/** How far an overdub's orange rises in the disc between looks at its backing, in pixels: finer would not show. */
private const val FILL_STEP_PX = 0.5f

/** Once the backing has ended, the full orange breathes down to this and back (1 = opaque). */
private const val FULL_PULSE_LOW = 0.45f

/** How long the full orange takes each way, the pace of the RECORDING label's pulse. */
private const val FULL_PULSE_MS = 900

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
        interaction = cardTaps(selection, playing, locked, PlainRipple(shade), onPlay, onToggleSelect),
    ) {
        // The same taps again on the play disc, which takes its own presses to show them as a ring round itself.
        // To a screen reader the card stays one thing.
        val discTaps = cardTaps(selection, playing, locked, PlainRipple(shade, PressReach), onPlay, onToggleSelect)
        CardHeader(
            recording = recording,
            playback = playback,
            looping = looping,
            overdub = overdub,
            locked = locked,
            selection = selection,
            discTaps = Modifier.clearAndSetSemantics { }.then(discTaps),
            actions = actions,
            onRename = onRename,
            onTrim = onTrim,
            onDelete = onDelete,
        )
        PlaybackRow(recording, playback, visible = playback != null && !selecting, locked, actions)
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
                    .then(if (marquee) Modifier.fadeWhenCut { fullWidth }.basicMarquee(iterations = 1) else Modifier),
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
            if (recording.wav) WavMark(Modifier.alignByBaseline())
        }
    }
}

/** The small orange "wav" after a WAV recording's length, with a faint glow of its own colour. */
@Composable
private fun WavMark(modifier: Modifier) {
    val glow = with(LocalDensity.current) { WavGlow.toPx() }
    Text(
        text = stringResource(R.string.wav_mark),
        color = LoudOrange,
        style = SmallType.copy(
            fontWeight = FontWeight.Medium,
            shadow = Shadow(LoudOrange.copy(alpha = WAV_GLOW_ALPHA), Offset.Zero, glow),
        ),
        maxLines = 1,
        modifier = modifier.padding(start = WavGap),
    )
}

/**
 * The yellow bookmark beside a bookmarked recording's name. A new one drops in from above, bouncing as it
 * lands and growing from small; a removed one grows a little as it fades away. Like the loop sign, it
 * appears and leaves in place rather than sliding the name aside.
 */
@Composable
private fun BookmarkMark(bookmarked: Boolean) {
    AnimatedVisibility(
        visible = bookmarked,
        enter = fadeIn(tween(ICON_IN_MS)) +
            slideInVertically(spring(BOOKMARK_DAMPING, BOOKMARK_STIFFNESS)) { -it } +
            scaleIn(spring(BOOKMARK_DAMPING, BOOKMARK_STIFFNESS), initialScale = BOOKMARK_START_SCALE),
        // A removed one turns faint at once, then swells a little as it fades away.
        exit = fadeOut(ghostThenGone()) +
            scaleOut(tween(BOOKMARK_OUT_MS, easing = EaseOutSoft), targetScale = BOOKMARK_OUT_SCALE),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_bookmark),
            contentDescription = stringResource(R.string.bookmarked),
            tint = BookmarkYellow,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(16.dp),
        )
    }
}

/** Drops to a faint ghost almost at once, then fades out the rest of the way while it grows. */
private fun ghostThenGone() = keyframes {
    durationMillis = BOOKMARK_OUT_MS
    1f at 0 using EaseOutSoft
    BOOKMARK_GHOST_ALPHA at BOOKMARK_GHOST_MS using EaseSteady
}

/**
 * Fades the end of a sliding name softly into the card when it is wider ([fullWidth]) than its room,
 * instead of cutting it off.
 */
private fun Modifier.fadeWhenCut(fullWidth: () -> Int): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (fullWidth() <= size.width) return@drawWithContent
        // A mask, not a colour on screen: it keeps the name as it is, then thins it out to nothing.
        val fade = Brush.horizontalGradient(
            listOf(Color.Black, Color.Transparent),
            startX = size.width - TitleFade.toPx(),
            endX = size.width,
        )
        drawRect(fade, blendMode = BlendMode.DstIn)
    }

/** A small icon popping up in place, after [delayMs]: fading in and springing up from small. */
private fun iconPopIn(delayMs: Int = 0) =
    fadeIn(tween(ICON_IN_MS, delayMs)) + scaleIn(spring(ICON_DAMPING, ICON_STIFFNESS), initialScale = ICON_POP_SCALE)

/** A small icon fading and shrinking away in place. */
private fun iconPopOut() = fadeOut(tween(ICON_OUT_MS)) + scaleOut(tween(ICON_OUT_MS), targetScale = ICON_POP_SCALE)

private enum class Disc { PlayPause, Overdub, Unchecked, Checked }

/**
 * How much of an overdub's backing, [lengthMs] long, has played, 0..1, while [overdub] gives the take's captured
 * time; it keeps its last value after. Looked at once per [FILL_STEP_PX] of the disc's fill, and only while in view.
 */
@Composable
private fun rememberBackingFill(overdub: (() -> Long)?, lengthMs: Long, loop: Boolean): State<Float> {
    val heightPx = with(LocalDensity.current) { DiscSize.toPx() }
    val captured by rememberUpdatedState(overdub)
    // Right from its first frame, so a card scrolled back into view never shows it empty for a moment.
    return produceState(overdub?.let { backingShare(it(), lengthMs, loop) } ?: 0f, overdub != null, lengthMs, loop) {
        val stepMs = (lengthMs * FILL_STEP_PX / heightPx).toLong()
        while (true) {
            value = backingShare((captured ?: break)(), lengthMs, loop)
            withFrameMillis { } // waits while the app is out of view
            delay(stepMs)
        }
    }
}

/**
 * The round disc at the start of a card. It turns glossy red when [lit]: its recording is the
 * current one, or, in selection mode, it is checked (a check box that turns red with a white tick).
 * Its play sign turns into the pause sign and back with [playing], the disc dipping in a touch on the way.
 * During an overdub, orange rises in it as the backing plays ([fill]) and breathes once the backing has ended.
 * It takes its own presses ([taps]), so that they show as a shade round it and not across the card.
 */
@Composable
private fun PlayDisc(disc: Disc, playing: Boolean, lit: Boolean, fill: State<Float>, taps: Modifier) {
    val toPause by animateFloatAsState(if (playing) 1f else 0f, spring(ICON_DAMPING, ICON_STIFFNESS), label = "toPause")
    val red by animateFloatAsState(if (lit) 1f else 0f, tween(DISC_LIGHT_MS, easing = EaseOutSoft), label = "red")
    val orange = orangeAlpha(overdub = disc == Disc.Overdub, fill)
    val plain = MaterialTheme.colorScheme.surfaceContainerHighest
    val tint by animateColorAsState(
        if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        tween(DISC_LIGHT_MS),
        label = "tint",
    )
    Box(
        Modifier
            .size(DiscSize)
            .then(taps)
            .graphicsLayer {
                // Smallest half-way through the change; the spring's overshoot swells it a touch after.
                val scale = 1f - DISC_DIP * 4f * toPause * (1f - toPause)
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .drawBehind {
                drawRect(plain)
                if (red > 0f) drawRect(glossyRed(size.height), alpha = red)
                val shown = orange()
                if (shown > 0f) clipRect(top = size.height * (1f - fill.value)) { drawRect(LoudOrange, alpha = shown) }
                if (red > 0f) drawRect(sheen(size.width, size.height, 0.22f), alpha = red)
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = disc,
            transitionSpec = { iconPopIn(ICON_IN_DELAY_MS).togetherWith(iconPopOut()) },
            label = "discIcon",
        ) { shown ->
            when (shown) {
                Disc.Unchecked -> Box(
                    Modifier
                        .size(24.dp)
                        .border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                )

                Disc.PlayPause -> PlayPauseGlyph(toPause.coerceIn(0f, 1f), tint, Modifier.size(26.dp))

                else -> Icon(
                    painter = painterResource(if (shown == Disc.Checked) R.drawable.ic_check else R.drawable.ic_mic),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

/**
 * How strongly the disc's orange [fill] shows, read as it is drawn: fading in while [overdub] and out after,
 * and breathing once the backing has ended.
 */
@Composable
private fun orangeAlpha(overdub: Boolean, fill: State<Float>): () -> Float {
    val orange by animateFloatAsState(
        if (overdub) 1f else 0f,
        tween(DISC_LIGHT_MS, easing = EaseOutSoft),
        label = "orange",
    )
    val full by remember(fill) { derivedStateOf { fill.value >= 1f } }
    val breath = if (overdub && full && !reduceMotion()) {
        rememberInfiniteTransition(label = "full").animateFloat(
            initialValue = 1f,
            targetValue = FULL_PULSE_LOW,
            animationSpec = infiniteRepeatable(tween(FULL_PULSE_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "full",
        )
    } else {
        null
    }
    return { orange * (breath?.value ?: 1f) }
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
