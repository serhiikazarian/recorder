package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far a row can be pulled at most: it follows the finger at first, then resists more and more. */
private val PULL_REACH = 120.dp

/** How far a row must be pulled for letting go to bookmark it, or take the bookmark off. */
private val PULL_ARM = 56.dp

/** How bouncy the row is as it springs back after letting go (1 = no bounce). */
private const val RETURN_DAMPING = 0.45f

/** How briskly the row springs back. */
private const val RETURN_STIFFNESS = 500f

/** A row's pull: the finger's travel since it took hold, and where the row is drawn after the tension. */
@Stable
private class Pull(val reach: Float, val arm: Float) {
    var travel = 0f
    var shown by mutableFloatStateOf(0f)
    var holding = false
    var settling: Job? = null
    val armed get() = shown >= arm

    /** Follows the finger one for one at first, then ever more slowly, never past [reach]. */
    fun stretch(x: Float) = reach * (1f - exp(-x / reach))

    fun unstretch(y: Float) = if (y <= 0f) 0f else -reach * ln(1f - (y / reach).coerceAtMost(0.99f))
}

/**
 * Swiping [content] to the right bookmarks it, or takes the bookmark off when [bookmarked]. The row
 * follows the finger under growing tension, with a tick once it is far enough; let go, it springs
 * back with a bounce and [onToggle] runs if it got that far.
 * Vertical scrolling and the seek bar keep their own drags.
 */
@Composable
internal fun SwipeToBookmark(
    bookmarked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val pull = remember(density) { with(density) { Pull(PULL_REACH.toPx(), PULL_ARM.toPx()) } }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val drag = rememberDraggableState { delta ->
        if (!pull.holding) {
            // Taking hold, maybe of a row still bouncing back.
            pull.holding = true
            pull.settling?.cancel()
            pull.travel = pull.unstretch(pull.shown)
        }
        val wasArmed = pull.armed
        pull.travel = (pull.travel + delta).coerceAtLeast(0f)
        pull.shown = pull.stretch(pull.travel)
        if (pull.armed && !wasArmed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }
    val label = stringResource(if (bookmarked) R.string.action_unbookmark else R.string.action_bookmark)
    val action = CustomAccessibilityAction(label) {
        onToggle()
        true
    }
    Box(
        modifier
            .semantics { customActions = listOf(action) }
            .graphicsLayer { translationX = pull.shown }
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                enabled = enabled,
                onDragStopped = {
                    pull.holding = false
                    if (pull.armed) onToggle()
                    pull.settling = scope.launch {
                        animate(pull.shown, 0f, animationSpec = spring(RETURN_DAMPING, RETURN_STIFFNESS)) { at, _ ->
                            pull.shown = at
                        }
                    }
                },
            ),
    ) { content() }
}
