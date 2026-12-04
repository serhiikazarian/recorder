package io.github.serhiikazarian.recorder.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.BackgroundStatus
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock

/** The live waveform's height; lower on a short screen (sideways), so Mark keeps a margin below it. */
private val WaveHeight = 168.dp
private val WaveHeightShort = 112.dp

/** A screen shorter than this, in dp, gets the lower waveform. */
private const val SHORT_SCREEN_DP = 600

/** Room kept under the waveform for the "Too loud" light. */
private val ClipWarningHeight = 32.dp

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
    /** Playback speed, 1 = normal. */
    val speed: Float = 1f,
    /** Moments marked while the current recording was made, in ms from its start. */
    val markers: List<Long> = emptyList(),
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
    /** Records for a set time, in milliseconds, then stops and saves by itself. */
    val recordFor: (Long) -> Unit,
    val stop: () -> Unit,
    val pause: () -> Unit,
    val resume: () -> Unit,
    val discard: () -> Unit,
    /** Marks this moment of the recording in progress. */
    val mark: () -> Unit,
    val togglePlay: (Recording) -> Unit,
    /** Plays a recording from a point, opening it first if needed; the trim preview's play button. */
    val playFrom: (Recording, Long) -> Unit,
    val seek: (Long) -> Unit,
    /** A drag on a recording's seek bar, at a point; [seek] on letting go ends it. */
    val scrub: (Recording, Long) -> Unit,
    /** Makes playback pause by itself at a point (the trim's end handle); null plays on. */
    val stopAt: (Long?) -> Unit,
    /** Jumps the current recording forward, or back when negative, by milliseconds. */
    val skip: (Long) -> Unit,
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
    /** ⋮ > Microphone: which microphone, and raw sound. */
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
                RecordingPane(shown, levels, actions.mark)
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
private fun RecordingPane(active: RecState.Active, levels: () -> FloatArray, onMark: () -> Unit) {
    // No side margins: the waveform runs to the edges of the screen and fades into them.
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        StatusLabel(paused = active.paused)
        Spacer(Modifier.height(4.dp))
        BigTimer(active)
        if (active.timed) {
            Text(
                stringResource(R.string.recording_stops_at, formatClock(active.limitMs)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 16.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.weight(0.8f))
        val waveColor by animateColorAsState(
            if (active.paused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            tween(WAVE_DIM_MS, easing = EaseOutSoft),
            label = "wave",
        )
        val short = LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP
        val waveHeight = if (short) WaveHeightShort else WaveHeight
        Waveform(
            levels = levels,
            color = waveColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(waveHeight),
        )
        Spacer(Modifier.height(12.dp))
        // Keeps its room while dark, so the waveform does not jump when it lights.
        Box(Modifier.height(ClipWarningHeight), contentAlignment = Alignment.Center) { ClipWarning(active.uri, levels) }
        Spacer(Modifier.height(12.dp))
        MarkButton(active.marks, onMark)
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
