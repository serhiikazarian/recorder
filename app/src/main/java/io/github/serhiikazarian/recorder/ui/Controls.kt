package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState

/** How fast a side button fades in as it pops up. */
private const val SLOT_IN_MS = 180

/** How springy a side button pops up (1 = no bounce). */
private const val SLOT_DAMPING = 0.6f

/** How briskly a side button pops up. */
private const val SLOT_STIFFNESS = 500f

/** How small a side button starts as it pops in. */
private const val SLOT_IN_SCALE = 0.6f

/** How small a side button shrinks to as it goes. */
private const val SLOT_OUT_SCALE = 0.7f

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

/** How small pause and play shrink to and grow from as they swap. */
private const val SWAP_SCALE = 0.5f

/**
 * Discard, record and pause. A row under the screen; [vertical] when the phone is turned,
 * a column at its side, with a smaller record button.
 */
@Composable
internal fun ControlBar(
    active: RecState.Active?,
    countdown: Countdown,
    actions: RecorderActions,
    askDiscard: () -> Unit,
    vertical: Boolean,
) {
    var timing by rememberSaveable { mutableStateOf(false) }
    val paused = active?.paused == true
    val discardSlot = @Composable {
        SideSlot(visible = active != null) {
            RoundAction(
                icon = R.drawable.ic_delete,
                label = stringResource(R.string.action_discard),
                onClick = askDiscard,
            )
        }
    }
    val shutterSize = if (vertical) 80.dp else 96.dp
    val shutter = @Composable {
        MusicNoteCue(recording = active != null, size = shutterSize, sideways = vertical) {
            ShutterButton(
                recording = active != null,
                onClick = when {
                    active != null -> actions.stop
                    countdown.running -> countdown::cancel
                    else -> actions.record
                },
                // A long press records after 3, 2, 1, to put the phone down or get ready first.
                onLongClick = countdown::start.takeIf { active == null && !countdown.running },
                // A swipe up opens the timer, to record for a set time.
                onSwipeUp = { timing = true }.takeIf { active == null && !countdown.running },
                size = shutterSize,
            )
        }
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
    if (timing) {
        TimerDialog(
            onStart = { ms ->
                timing = false
                actions.recordFor(ms)
            },
            onDismiss = { timing = false },
        )
    }
}

/** Asks before the take is thrown away for good. [onClose] closes it, also before [onDiscard]; Cancel keeps it. */
@Composable
internal fun DiscardDialog(onDiscard: () -> Unit, onClose: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.discard_title),
        text = stringResource(R.string.discard_text),
        confirm = stringResource(R.string.action_discard),
        onConfirm = {
            onClose()
            onDiscard()
        },
        onDismiss = onClose,
    )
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
            enter =
            fadeIn(tween(SLOT_IN_MS)) + scaleIn(spring(SLOT_DAMPING, SLOT_STIFFNESS), initialScale = SLOT_IN_SCALE),
            exit = fadeOut(tween(SLOT_FADE_OUT_MS)) +
                scaleOut(tween(SLOT_SHRINK_MS, easing = EaseOutSoft), targetScale = SLOT_OUT_SCALE),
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
                        scaleIn(spring(SWAP_DAMPING, SWAP_STIFFNESS), initialScale = SWAP_SCALE)
                    )
                    .togetherWith(
                        fadeOut(tween(SWAP_OUT_MS)) + scaleOut(tween(SWAP_OUT_MS), targetScale = SWAP_SCALE),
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
