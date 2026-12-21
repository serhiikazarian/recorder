package io.github.serhiikazarian.recorder.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import kotlinx.coroutines.delay

/** How fast the recording screen and the list fade in as they swap. */
private const val PANE_IN_MS = 260

/** How long the incoming pane waits, so the old one is mostly gone first. */
private const val PANE_IN_DELAY_MS = 80

/** How softly the incoming pane grows to full size (1 = no bounce). */
private const val PANE_DAMPING = 0.85f

/** How briskly the incoming pane grows to full size. */
private const val PANE_STIFFNESS = 320f

/** How small the pane coming in starts. */
private const val PANE_IN_SCALE = 0.95f

/** How small the pane going out shrinks to. */
private const val PANE_OUT_SCALE = 0.98f

/** How fast the outgoing pane fades and shrinks away. */
private const val PANE_OUT_MS = 110

/**
 * How long the recording screen takes to come in once the sound it waited for is heard: it fades in and grows as a
 * pane does, then its waveform whips in (Serj: "fluid and beautiful", no pop).
 */
private const val HEARD_IN_MS = 900

/** How fast the recording waveform dims on pause and brightens on resume. */
private const val WAVE_DIM_MS = 400

/** One half of the red dot's slow pulse while recording. */
private const val BLINK_MS = 900

/** How faint the recording dot gets at the low of each blink. */
private const val BLINK_LOW = 0.25f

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

/** How faint the paused timer gets at the low of each breath. */
private const val BREATHE_LOW = 0.45f

/** The recording clock's size; smaller only on a screen too narrow for an hour's digits. */
private val ClockSize = 92.dp

/** The clock once hours show: its size is set to fit this from the first second, so it never shrinks mid-take. */
private const val CLOCK_WITH_HOURS = "0:00:00"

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
    /** Time the overdub's take has captured so far, which its backing keeps in step with. */
    val overdubMs: () -> Long = { 0L },
    /** Playback speed, 1 = normal. */
    val speed: Float = 1f,
    /** Held still (see [frozen]), so the seek bar does not glide on. */
    val still: Boolean = false,
) {
    /** This moment of playback, held still: the position no longer follows the player. */
    fun frozen(): PlaybackUi {
        val at = positionMs()
        return copy(positionMs = { at }, still = true)
    }
}

/** Everything the screen can ask for. No defaults, so a new action cannot be left unwired. */
class RecorderActions(
    val record: () -> Unit,
    /** Records once a voice or music is heard: the countdown's end. */
    val recordOnSound: () -> Unit,
    /** Records for a set time, in milliseconds, then stops and saves by itself. */
    val recordFor: (Long) -> Unit,
    val stop: () -> Unit,
    val pause: () -> Unit,
    val resume: () -> Unit,
    val discard: () -> Unit,
    val togglePlay: (Recording) -> Unit,
    /** Plays a recording from a point, opening it first if needed; the trim preview's play button. */
    val playFrom: (Recording, Long) -> Unit,
    val seek: (Long) -> Unit,
    /** Quiets playback while the trim's dot is held; [seek] on letting go plays on. */
    val hold: () -> Unit,
    /** A drag on a recording's seek bar, at a point; [seek] on letting go ends it. */
    val scrub: (Recording, Long) -> Unit,
    /** Keeps playback between the trim's handles: it pauses at the end, or loops back to the start; null plays on. */
    val stopAt: (LongRange?) -> Unit,
    /** Steps playback to the next speed. */
    val cycleSpeed: () -> Unit,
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
    /** ⋮ > Microphone: which microphone records. */
    val openMicrophone: () -> Unit,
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
    /** Search open with these words when the list first appears; for previews. */
    initialSearch: String? = null,
    /** Whether a stopped take or a copy, by id, is still being saved. */
    saving: (Long) -> Boolean = { false },
    /** The recordings listed ahead of their files, a copy or a take: each drops in when first shown. */
    ahead: () -> Set<Long> = { emptySet() },
) {
    val active = state as? RecState.Active
    val arrival = rememberArrival(active, saving, ahead)
    val countdown = rememberCountdown(
        recording = active != null,
        onTick = actions.countdownTick,
        onFinish = actions.recordOnSound,
    )
    // Asked by the discard button, and by a back swipe on the recording, which would otherwise leave the app.
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val askDiscard = { confirmDiscard = true }
    val panes = @Composable {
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
            initialSearch = initialSearch,
            countdown = countdown,
            askDiscard = askDiscard,
        )
    }
    val screen = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        // Not the keyboard's: Search's keyboard covers the controls, so the list under it stays where it is.
        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    // Turned sideways, the controls move to the side like a camera's, so the short screen
    // is left to the recordings.
    val sideways = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    PanesAndBar(sideways, screen, panes) { ControlBar(active, countdown, actions, askDiscard, vertical = sideways) }
    if (confirmDiscard) DiscardDialog(actions.discard) { confirmDiscard = false }
}

/**
 * The [panes] with the [bar] under them or, [sideways], beside them. Both stay in one place on the screen's tree
 * either way, so turning the phone keeps what they had open: a dialog, the selection, the search.
 */
@Composable
private fun PanesAndBar(
    sideways: Boolean,
    modifier: Modifier,
    panes: @Composable () -> Unit,
    bar: @Composable () -> Unit,
) {
    Layout(
        content = {
            panes()
            bar()
        },
        modifier = modifier,
    ) { (panesPart, barPart), constraints ->
        val barShown = barPart.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth - if (sideways) barShown.width else 0
        val height = constraints.maxHeight - if (sideways) 0 else barShown.height
        val panesShown = panesPart.measure(Constraints.fixed(width.coerceAtLeast(0), height.coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            panesShown.place(0, 0)
            barShown.place(if (sideways) panesShown.width else 0, if (sideways) 0 else panesShown.height)
        }
    }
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
    initialSearch: String?,
    countdown: Countdown,
    askDiscard: () -> Unit,
) {
    Box {
        AnimatedContent(
            // An overdub keeps the list on screen, with its backing recording marked.
            targetState = active.takeIf { playback.overdubId == null },
            contentKey = { it != null },
            transitionSpec = {
                (
                    fadeIn(tween(PANE_IN_MS, delayMillis = PANE_IN_DELAY_MS, easing = EaseOutSoft)) +
                        scaleIn(
                            spring(dampingRatio = PANE_DAMPING, stiffness = PANE_STIFFNESS),
                            initialScale = PANE_IN_SCALE,
                        )
                    )
                    .togetherWith(
                        fadeOut(tween(PANE_OUT_MS)) + scaleOut(tween(PANE_OUT_MS), targetScale = PANE_OUT_SCALE),
                    )
            },
            label = "pane",
        ) { shown ->
            if (shown != null) {
                RecordingPane(shown, levels, onBack = askDiscard)
            } else {
                LibraryPane(recordings, playback, background, actions, arrival, initialSelection, initialSearch)
            }
        }
        CountdownOverlay(countdown, listening = active?.listening == true, discard = actions.discard)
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
private fun RecordingPane(active: RecState.Active, levels: () -> FloatArray, onBack: () -> Unit) {
    // Back asks to discard ([onBack]); the pane shrinks a little with the swipe and grows back.
    val back = remember { BackPreview(leaves = false) }
    back.Follow(onBack = onBack)
    // No side margins: the waveform runs to the edges of the screen and fades into them. Nothing shows while it
    // waits for a sound, so a tap that cancels the wait fades the screen out without the clock showing through; once
    // heard, the screen comes in on one clock ([HEARD_IN_MS]), read only while drawing.
    val heard = remember { Animatable(if (active.listening) 0f else 1f) }
    val still = reduceMotion()
    LaunchedEffect(active.listening) {
        if (active.listening || heard.value == 1f) return@LaunchedEffect
        if (still) heard.snapTo(1f) else heard.animateTo(1f, tween(HEARD_IN_MS, easing = EaseSteady))
    }
    Column(
        Modifier
            .fillMaxSize()
            .then(back.modifier)
            .graphicsLayer {
                val ms = heard.value * HEARD_IN_MS
                val shown = EaseOutSoft.transform(((ms - PANE_IN_DELAY_MS) / PANE_IN_MS).coerceIn(0f, 1f))
                alpha = shown
                scaleX = PANE_IN_SCALE + (1 - PANE_IN_SCALE) * shown
                scaleY = scaleX
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        StatusLabel(paused = active.paused)
        Spacer(Modifier.height(4.dp))
        BigTimer(active)
        if (active.timed) {
            Text(
                stringResource(R.string.recording_stops_at, formatClock(active.limitMs)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = BodyType.merge(Digits),
            )
        }
        Spacer(Modifier.weight(0.8f))
        val waveColor by animateColorAsState(
            if (active.paused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            tween(WAVE_DIM_MS, easing = EaseOutSoft),
            label = "wave",
        )
        Waveform(
            levels = levels,
            scale = active.scale,
            color = waveColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp),
            reveal = { heard.value },
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StatusLabel(paused: Boolean) {
    // A slow, soft pulse rather than an on/off blink; none while paused. Read while drawing: nothing recomposes.
    val blink = if (paused || reduceMotion()) {
        null
    } else {
        rememberInfiniteTransition(label = "blink").animateFloat(
            initialValue = 1f,
            targetValue = BLINK_LOW,
            animationSpec = infiniteRepeatable(tween(BLINK_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "blink",
        )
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
                .graphicsLayer { alpha = blink?.value ?: 1f }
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
                style = NoteType,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = StateSpacing,
            )
        }
    }
}

@Composable
private fun BigTimer(active: RecState.Active) {
    // Counted in whole seconds and looked at once a second, as each one turns: nothing runs in between.
    val seconds by produceState(active.elapsedMs() / 1000, active) {
        value = active.elapsedMs() / 1000
        while (!active.paused) {
            delay(1000 - active.elapsedMs() % 1000)
            value = active.elapsedMs() / 1000
        }
    }
    val clock = formatClock(seconds * 1000)
    // While paused the digits breathe gently, so a glance tells it is not running. Read while drawing: the clock is
    // not rebuilt on every frame.
    val breathe = if (active.paused && !reduceMotion()) {
        rememberInfiniteTransition(label = "breathe").animateFloat(
            initialValue = 1f,
            targetValue = BREATHE_LOW,
            animationSpec = infiniteRepeatable(tween(BREATHE_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "breathe",
        )
    } else {
        null
    }
    val style = LocalTextStyle.current.merge(
        Digits,
    ).copy(fontWeight = FontWeight.SemiBold, letterSpacing = TimerSpacing)
    BoxWithConstraints(Modifier.padding(horizontal = 24.dp)) {
        val measurer = rememberTextMeasurer()
        // Sized in dp so a large system font cannot push the timer off the screen.
        val full = with(LocalDensity.current) { ClockSize.toSp() }
        val size = remember(constraints.maxWidth, full, style) {
            val width = measurer.measure(CLOCK_WITH_HOURS, style.copy(fontSize = full)).size.width
            full * minOf(1f, constraints.maxWidth.toFloat() / width)
        }
        Text(
            text = clock,
            modifier = Modifier.graphicsLayer { alpha = breathe?.value ?: 1f },
            color = MaterialTheme.colorScheme.onSurface,
            style = style.copy(fontSize = size),
            maxLines = 1,
        )
    }
}
