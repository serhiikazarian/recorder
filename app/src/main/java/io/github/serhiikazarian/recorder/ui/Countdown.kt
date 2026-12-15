package io.github.serhiikazarian.recorder.ui

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.EaseOutBack
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.draw.drawBehind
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

/** How long the count's end waits for the take to start before it gives up: the phone refused it, and said so. */
private const val START_WAIT_MS = 3_000L

/** How fast the countdown screen fades in and out. */
private const val OVERLAY_FADE_MS = 220

/** How fast the old number fades and shrinks away; the next one waits for it, so the two never overlap (Serj). */
private const val NUMBER_OUT_MS = 90

/** How fast each number fades in. */
private const val NUMBER_IN_MS = 160

/** How long each number takes to land, with a slight bounce. */
private const val NUMBER_LAND_MS = 320

/** How far the overlay hides the screen under the count (1 = wholly); waiting for a sound, it hides it wholly. */
private const val OVERLAY_ALPHA = 0.94f

/** How much larger a number starts as it drops in. */
private const val NUMBER_IN_SCALE = 1.35f

/** How small a number shrinks to as it goes. */
private const val NUMBER_OUT_SCALE = 0.8f

/** How tall the numbers are, in dp like the timer, so a large system font cannot overflow them. */
private val NumberSize = 160.dp

/**
 * 3, 2, 1 before recording starts, from a long press on the record button; then 0 until the take has started, which
 * waits for a voice or music ([RecState.Active.listening]).
 */
@Stable
class Countdown internal constructor(
    private val state: MutableState<Int?>,
    /** [SystemClock.elapsedRealtime] at which the number on screen moves on. */
    internal val nextAt: MutableLongState,
) {
    /** The last number shown, kept after a cancel so the screen fades out on it, not on "Listening…" (Serj). */
    private var last = state.value ?: COUNT_FROM

    /** The number on screen, 0 once counted out; the last one shown when not counting. */
    val count: Int get() = state.value ?: last
    val running: Boolean get() = state.value != null

    fun start() {
        nextAt.longValue = SystemClock.elapsedRealtime() + STEP_MS
        state.value = COUNT_FROM
        last = COUNT_FROM
    }

    fun cancel() {
        state.value = null
    }

    /** The next number, or finished (false) when the last one has run out. */
    internal fun step(): Boolean {
        val shown = state.value ?: return false
        nextAt.longValue += STEP_MS
        state.value = shown - 1
        last = shown - 1
        return shown > 1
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
        if (recording || count == 0) {
            if (!recording) delay(START_WAIT_MS)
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
 * Veils the screen and shows the number, large, then that it is [listening]. A tap anywhere cancels: the count, or
 * the take waiting for its sound ([discard]). It leaves the screen entirely when done, or it would keep the touches
 * meant for what is under it.
 */
@Composable
fun CountdownOverlay(countdown: Countdown, listening: Boolean, discard: () -> Unit) {
    val count = if (listening) 0 else countdown.count
    // The take waiting for its sound has nothing yet to show under the veil: no clock, no level (Serj).
    val veil by animateFloatAsState(
        if (listening) 1f else OVERLAY_ALPHA,
        if (reduceMotion()) snap() else tween(OVERLAY_FADE_MS, easing = EaseOutSoft),
        label = "veil",
    )
    val shade = MaterialTheme.colorScheme.background
    AnimatedVisibility(
        visible = countdown.running || listening,
        enter = fadeIn(tween(OVERLAY_FADE_MS, easing = EaseOutSoft)),
        exit = fadeOut(tween(OVERLAY_FADE_MS, easing = EaseOutSoft)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // Read while drawing: the fade redraws, it does not recompose.
                .drawBehind { drawRect(shade.copy(alpha = veil)) }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.countdown_cancel),
                    onClick = if (listening) discard else countdown::cancel,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CountNumber(count)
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

/** The number on screen as it counts down, or that the take listens ([count] 0). */
@Composable
private fun CountNumber(count: Int) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            // Each number shrinks away, then the next drops in from slightly larger.
            (
                fadeIn(tween(NUMBER_IN_MS, delayMillis = NUMBER_OUT_MS)) +
                    scaleIn(
                        tween(NUMBER_LAND_MS, delayMillis = NUMBER_OUT_MS, easing = EaseOutBack),
                        initialScale = NUMBER_IN_SCALE,
                    )
                )
                .togetherWith(
                    fadeOut(tween(NUMBER_OUT_MS)) +
                        scaleOut(tween(NUMBER_OUT_MS), targetScale = NUMBER_OUT_SCALE),
                )
                // Unclipped: a number landing larger than its box would lose its edges (Serj: "clipped").
                .using(SizeTransform(clip = false))
        },
        contentAlignment = Alignment.Center,
        label = "count",
    ) { shown ->
        if (shown == 0) {
            Text(
                text = stringResource(R.string.countdown_listening),
                color = MaterialTheme.colorScheme.onSurface,
                style = HeadingType,
            )
        } else {
            Text(
                text = shown.toString(),
                color = MaterialTheme.colorScheme.onSurface,
                // Sized in dp, like the timer, so a large system font cannot overflow it.
                fontSize = with(LocalDensity.current) { NumberSize.toSp() },
                fontWeight = FontWeight.SemiBold,
                style = Digits,
                maxLines = 1,
            )
        }
    }
}
