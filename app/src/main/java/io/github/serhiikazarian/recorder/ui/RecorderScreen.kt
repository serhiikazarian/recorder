package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.formatClock
import io.github.serhiikazarian.recorder.tenths

data class PlaybackUi(
    val id: Long? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

class RecorderActions(
    val record: () -> Unit = {},
    val stop: () -> Unit = {},
    val pause: () -> Unit = {},
    val resume: () -> Unit = {},
    val discard: () -> Unit = {},
    val togglePlay: (Recording) -> Unit = {},
    val seek: (Long) -> Unit = {},
    val rename: (Recording, String) -> Unit = { _, _ -> },
    val delete: (Recording) -> Unit = {},
    val share: (Recording) -> Unit = {},
)

/**
 * The whole app on one screen: the library of recordings, which gives way to a
 * large timer and waveform while recording. The round button at the bottom never moves.
 */
@Composable
fun RecorderScreen(
    state: RecState,
    levels: FloatArray,
    recordings: List<Recording>?,
    playback: PlaybackUi,
    snackbar: SnackbarHostState,
    actions: RecorderActions,
) {
    val active = state as? RecState.Active
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AnimatedContent(
                targetState = active,
                contentKey = { it != null },
                transitionSpec = {
                    (fadeIn(tween(220, delayMillis = 90)) + scaleIn(tween(220, delayMillis = 90), 0.96f))
                        .togetherWith(fadeOut(tween(90)))
                },
                label = "pane",
            ) { shown ->
                if (shown != null) {
                    RecordingPane(shown, levels)
                } else {
                    LibraryPane(recordings, playback, actions)
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
        ControlBar(active, actions)
    }
}

@Composable
private fun RecordingPane(active: RecState.Active, levels: FloatArray) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        StatusLabel(paused = active.paused)
        Spacer(Modifier.height(4.dp))
        BigTimer(active)
        Text(
            text = active.name,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(0.8f))
        Waveform(
            levels = levels,
            color = if (active.paused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp),
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StatusLabel(paused: Boolean) {
    val blink by rememberInfiniteTransition(label = "blink").animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "blink",
    )
    val color = if (paused) MaterialTheme.colorScheme.onSurfaceVariant else RecordRed
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(9.dp)
                .alpha(if (paused) 1f else blink)
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = stringResource(if (paused) R.string.state_paused else R.string.state_recording).uppercase(),
            color = color,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 2.2.sp,
        )
    }
}

@Composable
private fun BigTimer(active: RecState.Active) {
    // Counted in tenths of a second, so the text recomposes ten times a second, not every frame.
    val deciseconds by produceState(active.elapsedMs() / 100, active) {
        value = active.elapsedMs() / 100
        while (!active.paused) {
            withFrameMillis { value = active.elapsedMs() / 100 }
        }
    }
    val elapsed = deciseconds * 100
    val clock = formatClock(elapsed)
    // Sized in dp so a large system font cannot push the timer off the screen.
    val density = LocalDensity.current
    val big = with(density) { (if (clock.length > 5) 68.dp else 92.dp).toSp() }
    val small = with(density) { (if (clock.length > 5) 30.dp else 38.dp).toSp() }
    Row {
        Text(
            text = clock,
            modifier = Modifier.alignByBaseline(),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = big,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            letterSpacing = (-2).sp,
            maxLines = 1,
        )
        Text(
            text = ".${tenths(elapsed)}",
            modifier = Modifier.alignByBaseline(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = small,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
private fun ControlBar(active: RecState.Active?, actions: RecorderActions) {
    var confirmDiscard by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 26.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SideSlot(visible = active != null) {
            RoundAction(
                icon = R.drawable.ic_delete,
                label = stringResource(R.string.action_discard),
                onClick = { confirmDiscard = true },
            )
        }
        Spacer(Modifier.width(30.dp))
        ShutterButton(
            recording = active != null,
            onClick = if (active != null) actions.stop else actions.record,
        )
        Spacer(Modifier.width(30.dp))
        SideSlot(visible = active != null) {
            val paused = active?.paused == true
            RoundAction(
                icon = if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                label = stringResource(if (paused) R.string.action_resume else R.string.action_pause),
                onClick = if (paused) actions.resume else actions.pause,
            )
        }
    }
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

/** Keeps its place in the row whether or not the button inside is showing. */
@Composable
private fun SideSlot(visible: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + scaleIn(initialScale = 0.6f),
            exit = fadeOut() + scaleOut(targetScale = 0.6f),
        ) {
            content()
        }
    }
}

@Composable
private fun RoundAction(icon: Int, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
        )
    }
}

/** A ring with a red disc that folds into a rounded square while recording. */
@Composable
fun ShutterButton(recording: Boolean, onClick: () -> Unit, size: Dp = 96.dp) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(stiffness = 600f), label = "press")
    val inner by animateDpAsState(if (recording) size * 0.36f else size * 0.8f, spring(0.7f, 500f), label = "inner")
    val corner by animateDpAsState(if (recording) size * 0.09f else size * 0.4f, spring(0.7f, 500f), label = "corner")
    val label = stringResource(if (recording) R.string.action_stop else R.string.action_record)
    Box(
        Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.White),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(inner)
                .background(RecordRed, RoundedCornerShape(corner)),
        )
    }
}
