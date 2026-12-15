package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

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

/** How round the stop square's corners are, as a share of the button: small, so it reads as a crisp square. */
private const val STOP_CORNER = 0.04f

/** How much the disc overshoots as it folds into the square (1 = no overshoot). */
private const val MORPH_DAMPING = 0.62f

/** How briskly the disc folds into the square and back. */
private const val MORPH_STIFFNESS = 380f

/** How far up a finger swipes from the record button to open the timer. */
private val SwipeUpReach = 48.dp

/** How fast the record button's glow narrows when recording starts. */
private const val GLOW_MS = 300

/** How long the welcome light waits once the app's first frame is on screen, so Android's opening animation is over. */
private const val WELCOME_WAIT_MS = 500

/** How long the welcome light takes to cross the record button. */
private const val WELCOME_MS = 1_100

/** How wide the welcome light's band is: half of it, as a share of the button's diagonal. */
private const val WELCOME_BAND = 0.22f

/** How bright the welcome light is at its middle (white over the red). */
private const val WELCOME_LIGHT = 0.6f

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

/**
 * A ring with a red disc that folds into a square while recording; [onSwipeUp] for a finger swiped up from it.
 * [welcome] is where the welcome light is on its way across, 0..1 (the pictures set it).
 */
@Composable
fun ShutterButton(
    recording: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onSwipeUp: (() -> Unit)? = null,
    size: Dp = 96.dp,
    welcome: () -> Float = rememberWelcome(skip = recording),
) {
    val interaction = remember { MutableInteractionSource() }
    val swell = rememberPressSwell(interaction)
    // The disc folds into the square with a soft overshoot.
    val morph = spring<Dp>(dampingRatio = MORPH_DAMPING, stiffness = MORPH_STIFFNESS)
    val inner by animateDpAsState(if (recording) size * 0.36f else size * 0.8f, morph, label = "inner")
    val corner by animateDpAsState(if (recording) size * STOP_CORNER else size * 0.4f, morph, label = "corner")
    val glow by animateDpAsState(if (recording) 4.dp else 8.dp, tween(GLOW_MS), label = "glow")
    val label = stringResource(if (recording) R.string.action_stop else R.string.action_record)
    val timedLabel = stringResource(R.string.action_record_timed)
    // Read when the swipe ends, so the gesture never restarts as the screen changes.
    val swipe = rememberUpdatedState(onSwipeUp)
    val haptics = LocalHapticFeedback.current
    val ring = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = swell()
                scaleY = swell()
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
            .swipeUp(onSwipeUp != null, timedLabel) {
                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                swipe.value?.invoke()
            }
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
                    val at = welcome()
                    if (at > 0f && at < 1f) drawRect(welcomeLight(this.size.width, this.size.height, at))
                },
        )
    }
}

/**
 * On each new showing (not a turn of the phone), unless [skip], a band of light crosses the button once from the
 * top left to the bottom right, after the first frame is on screen. Its place, 0..1, read while drawing; it stays 0
 * under reduce motion and in the pictures.
 */
@Composable
internal fun rememberWelcome(skip: Boolean): () -> Float {
    val sweep = remember { Animatable(0f) }
    var done by rememberSaveable { mutableStateOf(false) }
    val still = skip || reduceMotion() || LocalInspectionMode.current
    LaunchedEffect(Unit) {
        if (done || still) return@LaunchedEffect
        awaitShowing()
        sweep.animateTo(1f, tween(WELCOME_MS, easing = EaseInOutSoft))
        done = true
    }
    return { sweep.value }
}

/**
 * The welcome's band of white light, [at] 0..1 of its way along the diagonal; at 0 and 1 it lies wholly off the
 * button, so it slides in at the top left corner and out at the bottom right one.
 */
internal fun welcomeLight(width: Float, height: Float, at: Float): Brush {
    val middle = -WELCOME_BAND + at * (1 + 2 * WELCOME_BAND)
    return Brush.linearGradient(
        listOf(Color.Transparent, Color.White.copy(alpha = WELCOME_LIGHT), Color.Transparent),
        start = Offset(width, height) * (middle - WELCOME_BAND),
        end = Offset(width, height) * (middle + WELCOME_BAND),
    )
}

/** Waits for the frame after the first one, when the screen is showing, and for Android's opening motion to end. */
private suspend fun awaitShowing() {
    withFrameNanos {}
    delay(WELCOME_WAIT_MS.toLong())
}

/**
 * Pressed, the button swells to [to] and, let go, settles back with a soft bounce. A quick tap still reaches
 * the full swell before settling. It is drawn larger, not laid out larger, so nothing around it moves. With
 * [greet], it also pops once by itself on each new showing, with the welcome light ([rememberWelcome]).
 * The scale to draw at, read while drawing.
 */
@Composable
internal fun rememberPressSwell(
    interaction: MutableInteractionSource,
    to: Float = POP_SCALE,
    greet: Boolean = false,
): () -> Float {
    val scale = remember { Animatable(1f) }
    var greeted by rememberSaveable { mutableStateOf(!greet) }
    val still = reduceMotion() || LocalInspectionMode.current
    LaunchedEffect(interaction, still) {
        if (still) {
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        if (!greeted) {
            launch {
                awaitShowing()
                greeted = true
                scale.popBack(to)
            }
        }
        interaction.interactions.filterIsInstance<PressInteraction>().collectLatest {
            when (it) {
                is PressInteraction.Press -> scale.animateTo(to, spring(POP_DAMPING, POP_STIFFNESS))
                is PressInteraction.Release, is PressInteraction.Cancel -> scale.popBack(to)
            }
        }
    }
    return { scale.value }
}

/** Reaches [to] quickly, then settles back to its size with a soft bounce. */
private suspend fun Animatable<Float, AnimationVector1D>.popBack(to: Float) {
    animateTo(to, spring(stiffness = POP_FINISH_STIFFNESS))
    animateTo(1f, spring(dampingRatio = SETTLE_DAMPING, stiffness = SETTLE_STIFFNESS))
}

/**
 * Calls [onSwipeUp] once a finger that came down here has moved [SwipeUpReach] up, wherever it is by then.
 * The move cancels the tap and the long press. Screen readers get it as an action named [label].
 */
private fun Modifier.swipeUp(enabled: Boolean, label: String, onSwipeUp: () -> Unit): Modifier = if (!enabled) {
    this
} else {
    pointerInput(Unit) {
        val reach = SwipeUpReach.toPx()
        var pulled = 0f
        detectVerticalDragGestures(onDragStart = { pulled = 0f }) { change, dy ->
            change.consume()
            pulled -= dy
            if (pulled >= reach) {
                pulled = Float.NEGATIVE_INFINITY // once per swipe
                onSwipeUp()
            }
        }
    }.semantics {
        customActions = listOf(
            CustomAccessibilityAction(label) {
                onSwipeUp()
                true
            },
        )
    }
}
