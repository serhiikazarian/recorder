package io.github.serhiikazarian.recorder.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** How far a surface leans with the finger at the end of a back swipe. */
private val Lean = 10.dp

/** How quickly a closing surface fades once the swipe is let go. */
private const val FADE_MS = 120

/**
 * Follows Android's back gesture as the system apps do. While the swipe is held, the surface
 * drawn with [modifier] shrinks a little and leans with the finger; given up, it springs back.
 * Let go past the threshold, a surface that [leaves] (a dialog) fades out before its back action
 * runs, and one that stays (the list in selection mode) grows back to full size after it.
 *
 * [Follow] listens for the gesture and must be composed in the window it arrives in: inside a
 * dialog's content for a dialog. With reduce motion nothing moves; back still works.
 */
@Stable
internal class BackPreview(private val leaves: Boolean) {

    private val progress = Animatable(0f)
    private val fade = Animatable(1f)
    private var edge by mutableIntStateOf(BackEventCompat.EDGE_NONE)

    // Dialogs shrink further than a whole screen does, as in the system's own animations.
    private val shrink = if (leaves) 0.1f else 0.05f

    /** Read only while drawing, so the gesture redraws the surface and recomposes nothing. */
    val modifier = Modifier.graphicsLayer {
        val p = progress.value
        val scale = 1f - shrink * p
        scaleX = scale
        scaleY = scale
        translationX = Lean.toPx() * p * when (edge) {
            BackEventCompat.EDGE_LEFT -> 1f
            BackEventCompat.EDGE_RIGHT -> -1f
            else -> 0f
        }
        alpha = fade.value
    }

    @Composable
    fun Follow(enabled: Boolean = true, onBack: () -> Unit) {
        val scope = rememberCoroutineScope()
        val still = reduceMotion()
        val currentOnBack by rememberUpdatedState(onBack)
        PredictiveBackHandler(enabled) { events ->
            try {
                events.collect {
                    edge = it.swipeEdge
                    if (!still) progress.snapTo(it.progress)
                }
            } catch (e: CancellationException) {
                scope.launch { progress.animateTo(0f, Settle) }
                throw e
            }
            if (leaves) {
                if (!still) fade.animateTo(0f, tween(FADE_MS))
                currentOnBack()
            } else {
                currentOnBack()
                scope.launch { progress.animateTo(0f, Settle) }
            }
        }
    }

    private companion object {
        val Settle = spring<Float>(dampingRatio = 0.8f, stiffness = 500f)
    }
}
