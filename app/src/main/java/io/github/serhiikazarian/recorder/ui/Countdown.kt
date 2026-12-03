package io.github.serhiikazarian.recorder.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.serhiikazarian.recorder.R
import kotlinx.coroutines.delay

/** 3, 2, 1 before recording starts, from a long press on the record button. */
@Stable
class Countdown internal constructor(private val state: MutableState<Int?>) {
    /** The number on screen; null when not counting. */
    val count: Int? get() = state.value
    val running: Boolean get() = state.value != null

    fun start() {
        state.value = COUNT_FROM
    }

    fun cancel() {
        state.value = null
    }
}

/** Calls [onFinish] when the count runs out. [recording] cancels it: something else started first. */
@Composable
fun rememberCountdown(recording: Boolean, onFinish: () -> Unit): Countdown {
    // Saved, so turning the phone mid-count carries on from the same number.
    val state = rememberSaveable { mutableStateOf<Int?>(null) }
    val countdown = remember(state) { Countdown(state) }
    val finish by rememberUpdatedState(onFinish)
    val haptics = LocalHapticFeedback.current
    val count = state.value

    LaunchedEffect(count, recording) {
        if (count == null) return@LaunchedEffect
        if (recording) {
            countdown.cancel()
            return@LaunchedEffect
        }
        // The long press already buzzed for the first number.
        if (count < COUNT_FROM) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        delay(1_000)
        if (count > 1) {
            state.value = count - 1
        } else {
            countdown.cancel()
            finish()
        }
    }

    // Leaving the app stops the count: the microphone may only start while Recorder is in front.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) countdown.cancel()
    }
    return countdown
}

/** Veils the screen and shows the number, large. A tap anywhere cancels. */
@Composable
fun CountdownOverlay(countdown: Countdown) {
    val count = countdown.count
    val background = MaterialTheme.colorScheme.background
    val veil by animateFloatAsState(if (count != null) VEIL else 0f, tween(220, easing = EaseOutSoft), label = "veil")
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { if (veil > 0f) drawRect(background.copy(alpha = veil)) }
            .clickable(
                enabled = count != null,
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
                (fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.55f, stiffness = 420f), initialScale = 1.35f))
                    .togetherWith(fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.8f))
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
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        }
        if (veil > 0f) {
            Text(
                text = stringResource(R.string.countdown_cancel),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
                    .graphicsLayer { alpha = veil / VEIL },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
            )
        }
    }
}

private const val COUNT_FROM = 3
private const val VEIL = 0.94f
