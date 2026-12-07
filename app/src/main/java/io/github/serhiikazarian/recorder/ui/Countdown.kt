package io.github.serhiikazarian.recorder.ui

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.serhiikazarian.recorder.R
import kotlinx.coroutines.delay

/** The number the countdown starts from. */
private const val COUNT_FROM = 3

/** How long each number stays on screen. */
private const val STEP_MS = 1_000L

/** How soon after a number appears it still counts as new, and clicks. */
private const val FRESH_MS = 200L

/** How fast the countdown screen fades in and out. */
private const val OVERLAY_FADE_MS = 220

/** How fast each number fades in. */
private const val NUMBER_IN_MS = 160

/** How bouncy each number lands (1 = no bounce). */
private const val NUMBER_DAMPING = 0.55f

/** How briskly each number lands. */
private const val NUMBER_STIFFNESS = 420f

/** How fast the old number fades away. */
private const val NUMBER_FADE_OUT_MS = 140

/** How fast the old number shrinks away. */
private const val NUMBER_SHRINK_MS = 160

/** 3, 2, 1 before recording starts, from a long press on the record button. */
@Stable
class Countdown internal constructor(
    private val state: MutableState<Int?>,
    /** [SystemClock.elapsedRealtime] at which the number on screen moves on. */
    internal val nextAt: MutableLongState,
) {
    /** The number on screen; null when not counting. */
    val count: Int? get() = state.value
    val running: Boolean get() = state.value != null

    fun start() {
        nextAt.longValue = SystemClock.elapsedRealtime() + STEP_MS
        state.value = COUNT_FROM
    }

    fun cancel() {
        state.value = null
    }

    /** The next number, or finished (false) when the last one has run out. */
    internal fun step(): Boolean {
        val shown = state.value ?: return false
        if (shown <= 1) {
            cancel()
            return false
        }
        nextAt.longValue += STEP_MS
        state.value = shown - 1
        return true
    }
}

/**
 * Calls [onTick] as each number appears and [onFinish] when the count runs out. [recording]
 * cancels it: something else started first.
 */
@Composable
fun rememberCountdown(recording: Boolean, onTick: () -> Unit, onFinish: () -> Unit): Countdown {
    // Saved, so turning the phone mid-count carries on from the same number, on the same beat.
    val state = rememberSaveable { mutableStateOf<Int?>(null) }
    val nextAt = rememberSaveable { mutableLongStateOf(0L) }
    val countdown = remember(state, nextAt) { Countdown(state, nextAt) }
    val tick by rememberUpdatedState(onTick)
    val finish by rememberUpdatedState(onFinish)
    val haptics = LocalHapticFeedback.current
    val count = state.value

    LaunchedEffect(count, recording) {
        if (count == null) return@LaunchedEffect
        if (recording) {
            countdown.cancel()
            return@LaunchedEffect
        }
        val left = countdown.nextAt.longValue - SystemClock.elapsedRealtime()
        // Clicks as the number appears, not again when the phone is turned partway through it.
        if (left > STEP_MS - FRESH_MS) tick()
        delay(left.coerceAtLeast(0))
        // Each new number buzzes; the long press already did for the first.
        if (countdown.step()) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) else finish()
    }

    // Leaving the app stops the count: the microphone may only start while Recorder is in front.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) countdown.cancel()
    }
    return countdown
}

/**
 * Veils the screen and shows the number, large. A tap anywhere cancels.
 * It leaves the screen entirely when done, or it would keep the touches meant for what is under it.
 */
@Composable
fun CountdownOverlay(countdown: Countdown) {
    val count = countdown.count
    AnimatedVisibility(
        visible = count != null,
        enter = fadeIn(tween(OVERLAY_FADE_MS, easing = EaseOutSoft)),
        exit = fadeOut(tween(OVERLAY_FADE_MS, easing = EaseOutSoft)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.countdown_cancel),
                    onClick = countdown::cancel,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    // Each number drops in from slightly larger and shrinks away as the next arrives.
                    (
                        fadeIn(tween(NUMBER_IN_MS)) +
                            scaleIn(spring(NUMBER_DAMPING, NUMBER_STIFFNESS), initialScale = 1.35f)
                        )
                        .togetherWith(
                            fadeOut(tween(NUMBER_FADE_OUT_MS)) + scaleOut(tween(NUMBER_SHRINK_MS), targetScale = 0.8f),
                        )
                        // Unclipped: a number landing larger than its box would lose its edges (Serj: "clipped").
                        .using(SizeTransform(clip = false))
                },
                contentAlignment = Alignment.Center,
                label = "count",
            ) { shown ->
                if (shown != null) {
                    Text(
                        text = shown.toString(),
                        color = MaterialTheme.colorScheme.onSurface,
                        // Sized in dp, like the timer, so a large system font cannot overflow it.
                        fontSize = with(LocalDensity.current) { 160.dp.toSp() },
                        fontWeight = FontWeight.SemiBold,
                        style = Digits,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = stringResource(R.string.countdown_cancel),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = NoteType,
            )
        }
    }
}
