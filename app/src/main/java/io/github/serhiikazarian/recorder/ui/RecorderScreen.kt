package io.github.serhiikazarian.recorder.ui

import android.content.ContentUris
import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance

/** How fast the recording screen and the list fade in as they swap. */
private const val PANE_IN_MS = 260

/** How long the incoming pane waits, so the old one is mostly gone first. */
private const val PANE_IN_DELAY_MS = 80

/** How softly the incoming pane grows to full size (1 = no bounce). */
private const val PANE_DAMPING = 0.85f

/** How briskly the incoming pane grows to full size. */
private const val PANE_STIFFNESS = 320f

/** How fast the outgoing pane fades and shrinks away. */
private const val PANE_OUT_MS = 110

/** How fast the recording waveform dims on pause and brightens on resume. */
private const val WAVE_DIM_MS = 400

/** One half of the red dot's slow pulse while recording. */
private const val BLINK_MS = 900

/** How fast the status colour changes between recording and paused. */
private const val STATUS_COLOR_MS = 300

/** How fast the new status word fades in. */
private const val STATUS_IN_MS = 220

/** How long the new status word waits before it fades in. */
private const val STATUS_IN_DELAY_MS = 60

/** How fast the old status word fades out. */
private const val STATUS_OUT_MS = 120

/** One half of the paused timer's slow breathing. */
private const val BREATHE_MS = 1_100

/** How fast a side button fades in as it pops up. */
private const val SLOT_IN_MS = 180

/** How springy a side button pops up (1 = no bounce). */
private const val SLOT_DAMPING = 0.6f

/** How briskly a side button pops up. */
private const val SLOT_STIFFNESS = 500f

/** How fast a side button fades away. */
private const val SLOT_FADE_OUT_MS = 120

/** How fast a side button shrinks away. */
private const val SLOT_SHRINK_MS = 140

/** How springy a round button is under a finger (1 = no bounce). */
private const val PRESS_DAMPING = 0.55f

/** How briskly a round button dips under a finger. */
private const val PRESS_STIFFNESS = 700f

/** How fast the new pause or play icon fades in. */
private const val SWAP_IN_MS = 180

/** How long the new pause or play icon waits before it fades in. */
private const val SWAP_IN_DELAY_MS = 40

/** How springy the new pause or play icon pops up (1 = no bounce). */
private const val SWAP_DAMPING = 0.6f

/** How briskly the new pause or play icon pops up. */
private const val SWAP_STIFFNESS = 600f

/** How fast the old pause or play icon fades and shrinks away. */
private const val SWAP_OUT_MS = 100

/** How much the record button swells under a finger. */
private const val POP_SCALE = 1.1f

/** How springy the record button swells when pressed (1 = no bounce). */
private const val POP_DAMPING = 0.7f

/** How briskly the record button swells when pressed. */
private const val POP_STIFFNESS = 900f

/** How briskly a quick tap finishes the swell before settling. */
private const val POP_FINISH_STIFFNESS = 1_500f

/** How bouncy the record button settles back when let go (1 = no bounce). */
private const val SETTLE_DAMPING = 0.4f

/** How briskly the record button settles back when let go. */
private const val SETTLE_STIFFNESS = 450f

/** How much the disc overshoots as it folds into the square (1 = no overshoot). */
private const val MORPH_DAMPING = 0.62f

/** How briskly the disc folds into the square and back. */
private const val MORPH_STIFFNESS = 380f

/** How fast the record button's glow narrows when recording starts. */
private const val GLOW_MS = 300

/**
 * What the library shows about playback. [positionMs] is read only by the progress bar,
 * so the position ticking along redraws that bar alone, not the whole list.
 */
data class PlaybackUi(
    val id: Long? = null,
    val playing: Boolean = false,
    val positionMs: () -> Long = { 0L },
    val durationMs: Long = 0,
    /** Recordings set to play on repeat. */
    val looped: Set<Long> = emptySet(),
    /** The recording a new one is being recorded over, if any. */
    val overdubId: Long? = null,
) {
    /** This moment of playback, held still: the position no longer follows the player. */
    fun frozen(): PlaybackUi {
        val at = positionMs()
        return copy(positionMs = { at })
    }
}

/** Everything the screen can ask for. No defaults, so a new action cannot be left unwired. */
class RecorderActions(
    val record: () -> Unit,
    val stop: () -> Unit,
    val pause: () -> Unit,
    val resume: () -> Unit,
    val discard: () -> Unit,
    val togglePlay: (Recording) -> Unit,
    /** Plays a recording from a point, opening it first if needed; the trim preview's play button. */
    val playFrom: (Recording, Long) -> Unit,
    val seek: (Long) -> Unit,
    /** A drag on a recording's seek bar, at a point; [seek] on letting go ends it. */
    val scrub: (Recording, Long) -> Unit,
    /** Makes playback pause by itself at a point (the trim's end handle); null plays on. */
    val stopAt: (Long?) -> Unit,
    val toggleLoop: (Recording) -> Unit,
    /** Bookmarks a recording, or takes its bookmark off. */
    val toggleBookmark: (Recording) -> Unit,
    /** Records a new part while this recording plays quietly. */
    val overdub: (Recording) -> Unit,
    /** Stops playback and lets the playing row fold back. */
    val closePlayer: () -> Unit,
    val rename: (Recording, String) -> Unit,
    /** Makes a new recording with the same sound, named as a copy. */
    val copy: (Recording) -> Unit,
    /** Keeps only the part between two points, in milliseconds. */
    val trim: (Recording, Long, Long) -> Unit,
    /** One recording from its menu, or several from selection mode. */
    val delete: (List<Recording>) -> Unit,
    val share: (List<Recording>) -> Unit,
    val openBackgroundSetup: () -> Unit,
    val checkForUpdates: () -> Unit,
    /** Each number of the 3, 2, 1 countdown, as it appears. */
    val countdownTick: () -> Unit,
)

/**
 * The whole app on one screen: the library of recordings, which gives way to a
 * large timer and waveform while recording. The round button at the bottom never moves.
 */
@Composable
fun RecorderScreen(
    state: RecState,
    /** Read only while drawing the waveform, so a new level redraws it and nothing else. */
    levels: () -> FloatArray,
    recordings: List<Recording>?,
    playback: PlaybackUi,
    snackbar: SnackbarHostState,
    actions: RecorderActions,
    background: BackgroundStatus = BackgroundStatus(),
    /** Recordings shown as selected when the list first appears; for previews. */
    initialSelection: Set<Long> = emptySet(),
) {
    val active = state as? RecState.Active
    val arrival = rememberArrival(active)
    val countdown = rememberCountdown(
        recording = active != null,
        onTick = actions.countdownTick,
        onFinish = actions.record,
    )
    val panes = @Composable { modifier: Modifier ->
        Panes(
            active = active,
            levels = levels,
            recordings = recordings,
            playback = playback,
            snackbar = snackbar,
            actions = actions,
            background = background,
            arrival = arrival,
            initialSelection = initialSelection,
            countdown = countdown,
            modifier = modifier,
        )
    }
    val screen = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .windowInsetsPadding(WindowInsets.safeDrawing)
    // Turned sideways, the controls move to the side like a camera's, so the short screen
    // is left to the recordings.
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        Row(screen) {
            panes(Modifier.weight(1f).fillMaxHeight())
            ControlBar(active, countdown, actions, vertical = true)
        }
    } else {
        Column(screen) {
            panes(Modifier.weight(1f).fillMaxWidth())
            ControlBar(active, countdown, actions, vertical = false)
        }
    }
}

/** Follows the recording being written; once it stops, it is the one to drop into the list. */
@Composable
private fun rememberArrival(active: RecState.Active?): Arrival {
    val arrival = remember { Arrival() }
    val writing = active?.uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
    var last by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(writing) {
        if (writing == null) arrival.id = last else last = writing
    }
    return arrival
}

/** The library or the recording in progress, with the countdown and messages on top. */
@Composable
private fun Panes(
    active: RecState.Active?,
    levels: () -> FloatArray,
    recordings: List<Recording>?,
    playback: PlaybackUi,
    snackbar: SnackbarHostState,
    actions: RecorderActions,
    background: BackgroundStatus,
    arrival: Arrival,
    initialSelection: Set<Long>,
    countdown: Countdown,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        AnimatedContent(
            // An overdub keeps the list on screen, with its backing recording marked.
            targetState = active.takeIf { playback.overdubId == null },
            contentKey = { it != null },
            transitionSpec = {
                (
                    fadeIn(tween(PANE_IN_MS, delayMillis = PANE_IN_DELAY_MS, easing = EaseOutSoft)) +
                        scaleIn(spring(dampingRatio = PANE_DAMPING, stiffness = PANE_STIFFNESS), initialScale = 0.95f)
                    )
                    .togetherWith(fadeOut(tween(PANE_OUT_MS)) + scaleOut(tween(PANE_OUT_MS), targetScale = 0.98f))
            },
            label = "pane",
        ) { shown ->
            if (shown != null) {
                RecordingPane(shown, levels)
            } else {
                LibraryPane(recordings, playback, background, actions, arrival, initialSelection)
            }
        }
        CountdownOverlay(countdown)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }
}

@Composable
private fun RecordingPane(active: RecState.Active, levels: () -> FloatArray) {
    // No side margins: the waveform runs to the edges of the screen and fades into them.
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        StatusLabel(paused = active.paused)
        Spacer(Modifier.height(4.dp))
        BigTimer(active)
        Spacer(Modifier.weight(0.8f))
        val waveColor by animateColorAsState(
            if (active.paused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            tween(WAVE_DIM_MS, easing = EaseOutSoft),
            label = "wave",
        )
        Waveform(
            levels = levels,
            color = waveColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp),
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StatusLabel(paused: Boolean) {
    val still = reduceMotion()
    // A slow, soft pulse rather than an on/off blink.
    val blink = if (still) {
        1f
    } else {
        val pulse by rememberInfiniteTransition(label = "blink").animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(BLINK_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "blink",
        )
        pulse
    }
    val color by animateColorAsState(
        if (paused) MaterialTheme.colorScheme.onSurfaceVariant else RecordRed,
        tween(STATUS_COLOR_MS),
        label = "status",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(9.dp)
                .graphicsLayer { alpha = if (paused) 1f else blink }
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(9.dp))
        AnimatedContent(
            targetState = paused,
            transitionSpec = {
                fadeIn(tween(STATUS_IN_MS, STATUS_IN_DELAY_MS)).togetherWith(fadeOut(tween(STATUS_OUT_MS)))
            },
            label = "statusText",
        ) { isPaused ->
            Text(
                text = stringResource(if (isPaused) R.string.state_paused else R.string.state_recording).uppercase(),
                color = color,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.2.sp,
            )
        }
    }
}

@Composable
private fun BigTimer(active: RecState.Active) {
    // Counted in whole seconds, so the text recomposes once a second, not every frame.
    val seconds by produceState(active.elapsedMs() / 1000, active) {
        value = active.elapsedMs() / 1000
        while (!active.paused) {
            withFrameMillis { value = active.elapsedMs() / 1000 }
        }
    }
    val clock = formatClock(seconds * 1000)
    // Sized in dp so a large system font cannot push the timer off the screen.
    val size = with(LocalDensity.current) { (if (clock.length > 5) 68.dp else 92.dp).toSp() }
    // While paused the digits breathe gently, so a glance tells it is not running.
    val breathe = if (active.paused && !reduceMotion()) {
        val value by rememberInfiniteTransition(label = "breathe").animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(tween(BREATHE_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "breathe",
        )
        value
    } else {
        1f
    }
    Text(
        text = clock,
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .graphicsLayer { alpha = breathe },
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = size,
        fontWeight = FontWeight.SemiBold,
        style = TextStyle(fontFeatureSettings = "tnum"),
        letterSpacing = (-2).sp,
        maxLines = 1,
    )
}

/**
 * Discard, record and pause. A row under the screen; [vertical] when the phone is turned,
 * a column at its side, with a smaller record button.
 */
@Composable
private fun ControlBar(active: RecState.Active?, countdown: Countdown, actions: RecorderActions, vertical: Boolean) {
    var confirmDiscard by remember { mutableStateOf(false) }
    val paused = active?.paused == true
    val discardSlot = @Composable {
        SideSlot(visible = active != null) {
            RoundAction(
                icon = R.drawable.ic_delete,
                label = stringResource(R.string.action_discard),
                onClick = { confirmDiscard = true },
            )
        }
    }
    val shutter = @Composable {
        ShutterButton(
            recording = active != null,
            onClick = when {
                active != null -> actions.stop
                countdown.running -> countdown::cancel
                else -> actions.record
            },
            // A long press records after 3, 2, 1, to put the phone down or get ready first.
            onLongClick = countdown::start.takeIf { active == null && !countdown.running },
            size = if (vertical) 80.dp else 96.dp,
        )
    }
    val pauseSlot = @Composable {
        SideSlot(visible = active != null) {
            RoundAction(
                icon = if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                label = stringResource(if (paused) R.string.action_resume else R.string.action_pause),
                onClick = if (paused) actions.resume else actions.pause,
            )
        }
    }
    ControlLayout(vertical, discardSlot, shutter, pauseSlot)
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.discard_title),
            text = stringResource(R.string.discard_text),
            confirm = stringResource(R.string.action_discard),
            onConfirm = {
                confirmDiscard = false
                actions.discard()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}

/** The three controls in a row under the screen, or, [vertical], in a column at its side. */
@Composable
private fun ControlLayout(
    vertical: Boolean,
    discard: @Composable () -> Unit,
    shutter: @Composable () -> Unit,
    pause: @Composable () -> Unit,
) {
    if (vertical) {
        // Laid out as the row looks with the phone turned to the left: pause above, discard below.
        Column(
            Modifier
                .fillMaxHeight()
                .padding(start = 12.dp, end = 26.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            pause()
            shutter()
            discard()
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 26.dp),
            horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            discard()
            shutter()
            pause()
        }
    }
}

/** Keeps its place in the bar whether or not the button inside is showing. */
@Composable
private fun SideSlot(visible: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(SLOT_IN_MS)) + scaleIn(spring(SLOT_DAMPING, SLOT_STIFFNESS), initialScale = 0.6f),
            exit = fadeOut(tween(SLOT_FADE_OUT_MS)) +
                scaleOut(tween(SLOT_SHRINK_MS, easing = EaseOutSoft), targetScale = 0.7f),
        ) {
            content()
        }
    }
}

@Composable
private fun RoundAction(icon: Int, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.9f else 1f,
        spring(dampingRatio = PRESS_DAMPING, stiffness = PRESS_STIFFNESS),
        label = "press",
    )
    Box(
        Modifier
            .size(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // Pause and play swap with a quick turn-and-fade instead of a hard cut.
        AnimatedContent(
            targetState = icon,
            transitionSpec = {
                (
                    fadeIn(tween(SWAP_IN_MS, SWAP_IN_DELAY_MS)) +
                        scaleIn(spring(SWAP_DAMPING, SWAP_STIFFNESS), initialScale = 0.5f)
                    )
                    .togetherWith(
                        fadeOut(tween(SWAP_OUT_MS)) + scaleOut(tween(SWAP_OUT_MS), targetScale = 0.5f),
                    )
            },
            label = "icon",
        ) { shown ->
            Icon(
                painter = painterResource(shown),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

/** A ring with a red disc that folds into a rounded square while recording. */
@Composable
fun ShutterButton(recording: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, size: Dp = 96.dp) {
    val interaction = remember { MutableInteractionSource() }
    // Pressed, the button swells and, let go, settles back with a soft bounce. A quick tap still
    // reaches the full swell before settling. It is drawn larger, not laid out larger, so nothing
    // around it moves.
    val scale = remember { Animatable(1f) }
    val still = reduceMotion()
    LaunchedEffect(interaction, still) {
        if (still) {
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        interaction.interactions.filterIsInstance<PressInteraction>().collectLatest {
            when (it) {
                is PressInteraction.Press -> scale.animateTo(POP_SCALE, spring(POP_DAMPING, POP_STIFFNESS))
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    scale.animateTo(POP_SCALE, spring(stiffness = POP_FINISH_STIFFNESS))
                    scale.animateTo(1f, spring(dampingRatio = SETTLE_DAMPING, stiffness = SETTLE_STIFFNESS))
                }
            }
        }
    }
    // The disc folds into the square with a soft overshoot.
    val morph = spring<Dp>(dampingRatio = MORPH_DAMPING, stiffness = MORPH_STIFFNESS)
    val inner by animateDpAsState(if (recording) size * 0.36f else size * 0.8f, morph, label = "inner")
    val corner by animateDpAsState(if (recording) size * 0.09f else size * 0.4f, morph, label = "corner")
    val glow by animateDpAsState(if (recording) 4.dp else 8.dp, tween(GLOW_MS), label = "glow")
    val label = stringResource(if (recording) R.string.action_stop else R.string.action_record)
    val ring = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(CircleShape)
            // The ring catches a touch of light at the top.
            .border(3.dp, Brush.verticalGradient(listOf(ring, ring.copy(alpha = 0.72f))), CircleShape)
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(color = MaterialTheme.colorScheme.onPrimary),
                role = Role.Button,
                onLongClickLabel = onLongClick?.let { stringResource(R.string.action_record_countdown) },
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(corner)
        Box(
            Modifier
                .size(inner)
                .shadow(glow, shape, ambientColor = RecordRed, spotColor = RecordRed)
                .clip(shape)
                .drawBehind {
                    drawRect(glossyRed(this.size.height))
                    drawRect(sheen(this.size.width, this.size.height))
                },
        )
    }
}
