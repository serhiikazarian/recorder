package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.AudioInput
import io.github.serhiikazarian.recorder.R
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.launch

/** How long the note lives, from leaving the button until it is gone. */
private const val NOTE_MS = 1_100

/** How fast the note comes into sight, as a share of its life. */
private const val NOTE_APPEAR = 0.1f

/** The share of its life the note spends rising out of the button. */
private const val NOTE_RISE = 0.36f

/** When the jiggle starts, as a share of the note's life: as the rise slows down. */
private const val NOTE_JIGGLE_FROM = 0.2f

/** When the note starts to fade, as a share of its life; the jiggle has died away by then. */
private const val NOTE_FADE_FROM = 0.72f

/** How far the jiggle may tilt the note each way, in degrees. */
private const val NOTE_TILT = 14f

/** How many times the note swings there and back, a little less each time. */
private const val NOTE_SWINGS = 2f

/** How small the note is as it leaves the button (1 = full size). */
private const val NOTE_START_SCALE = 0.4f

/** How much farther the note drifts while it fades, as a share of its rise. */
private const val NOTE_DRIFT = 0.22f

/** Each step, up and to the side, of a note that leaves at a slant: together as long as the straight way up. */
private const val NOTE_SLANT = 0.7071f

/** How big the note is. */
private val NoteSize = 28.dp

/** How far past the button's edge the middle of the note comes to rest. */
private val NoteClear = 26.dp

/**
 * The note at one moment: [travel] along its way out of the button (0 = the button's middle, 1 = at rest),
 * [tilt] in degrees, [scale] and [alpha] (1 = full size, solid).
 */
internal data class NotePose(val travel: Float, val tilt: Float, val scale: Float, val alpha: Float)

/**
 * The note at [life], 0 to 1: it rises out of the button growing and slowing down, jiggles a little less with
 * each swing until it is upright, then drifts on and fades.
 */
internal fun notePose(life: Float): NotePose {
    val rise = EaseOutSoft.transform((life / NOTE_RISE).coerceIn(0f, 1f))
    val swing = ((life - NOTE_JIGGLE_FROM) / (NOTE_FADE_FROM - NOTE_JIGGLE_FROM)).coerceIn(0f, 1f)
    val fade = ((life - NOTE_FADE_FROM) / (1f - NOTE_FADE_FROM)).coerceIn(0f, 1f)
    return NotePose(
        travel = rise + NOTE_DRIFT * EaseInFall.transform(fade),
        tilt = NOTE_TILT * (1f - swing) * sin(swing * NOTE_SWINGS * 2f * PI.toFloat()),
        scale = NOTE_START_SCALE + (1f - NOTE_START_SCALE) * rise,
        alpha = (life / NOTE_APPEAR).coerceIn(0f, 1f) * (1f - fade),
    )
}

/**
 * The record [button], [size] across, with music mode's sign: when a take starts in music mode a small red note
 * rises out of the button, jiggles and fades, where the start buzz is left out. It only draws: the take has
 * started by then, and touches pass through it. [sideways], with the phone turned, it leaves at a slant towards
 * the screen, clear of the pause button above.
 */
@Composable
internal fun MusicNoteCue(recording: Boolean, size: Dp, sideways: Boolean, button: @Composable () -> Unit) {
    val context = LocalContext.current
    val still = reduceMotion()
    val scope = rememberCoroutineScope()
    val life = remember { Animatable(1f) }
    // Only a start seen from here plays: a take already running when the screen opens has no note.
    var idle by remember { mutableStateOf(!recording) }
    LaunchedEffect(recording) {
        val starts = recording && idle
        idle = !recording
        if (starts && !still && AudioInput.music(context)) {
            // In the screen's own scope, so a take stopped at once still lets the note finish.
            scope.launch {
                life.snapTo(0f)
                life.animateTo(1f, tween(NOTE_MS, easing = EaseSteady))
            }
        }
    }
    // Composed only while it flies, and moved while drawing: nothing else on the screen is redrawn for it.
    val flying by remember { derivedStateOf { life.value < 1f } }
    Box(contentAlignment = Alignment.Center) {
        button()
        if (flying) Note(life = { life.value }, reach = size / 2 + NoteClear, sideways = sideways)
    }
}

/** The note itself, placed along its way of [reach] by its [life]. */
@Composable
private fun Note(life: () -> Float, reach: Dp, sideways: Boolean) {
    Icon(
        painterResource(R.drawable.ic_music),
        contentDescription = null,
        tint = RecordRed,
        modifier = Modifier
            .size(NoteSize)
            .graphicsLayer {
                val pose = notePose(life())
                val way = pose.travel * reach.toPx()
                translationX = if (sideways) -way * NOTE_SLANT else 0f
                translationY = if (sideways) -way * NOTE_SLANT else -way
                rotationZ = pose.tilt
                scaleX = pose.scale
                scaleY = pose.scale
                alpha = pose.alpha
            }
            .glow(),
    )
}
