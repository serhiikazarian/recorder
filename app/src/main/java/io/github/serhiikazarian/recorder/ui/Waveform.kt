package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.clipped
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.collectLatest

/** How often the recording service adds a new level (RecordingService.LEVEL_INTERVAL_MS). */
private const val LEVEL_STEP_MS = 60

/** How wide the strip fades into each of its edges; the same on both sides. */
private val EdgeFade = 72.dp

/** How fast the "Too loud" light comes on and goes off. */
private const val CLIP_FADE_MS = 150

/**
 * Input level over the last few seconds, newest on the right, fading out to the left.
 * Slots with no data yet are drawn as dots so the strip never looks empty. Both ends dissolve
 * into the edges rather than stopping short: new bars emerge from the right, old ones fade away
 * on the left.
 *
 * Each new level arrives every 60 ms; instead of jumping one bar to the left, the strip
 * glides there over that time, and the newest bar grows up from the centre line.
 *
 * [levels] is only read while drawing and inside the effect below, never during composition,
 * so new levels arriving 16 times a second redraw this strip without recomposing the screen.
 */
@Composable
fun Waveform(levels: () -> FloatArray, color: Color, modifier: Modifier = Modifier, clipColor: Color = RecordRed) {
    // 1 = the strip still sits one bar to the right of where it is heading, 0 = arrived.
    val glide = remember { Animatable(0f) }
    val still = reduceMotion()
    LaunchedEffect(still) {
        var previous: FloatArray? = null
        snapshotFlow { levels() }.collectLatest { current ->
            val isNewSample = previous != null && previous !== current && current.isNotEmpty()
            previous = current
            if (!isNewSample || still) {
                glide.snapTo(0f)
                return@collectLatest
            }
            glide.snapTo(1f)
            glide.animateTo(0f, tween(LEVEL_STEP_MS, easing = EaseSteady))
        }
    }

    Canvas(modifier.clipToBounds()) {
        val levels = levels()
        val bar = 4.dp.toPx()
        val step = bar + 4.dp.toPx()
        // The newest bar stands half a step in from the right edge, as the oldest does from the left.
        val right = size.width - step / 2
        if (right <= 0f) return@Canvas
        val count = (right / step).toInt() + 1
        val shift = glide.value
        val midY = size.height / 2
        val fade = EdgeFade.toPx()
        for (i in 0..count) {
            val index = levels.size - 1 - i
            val level = if (index >= 0) levels[index] else 0f
            // Squared: quiet rooms stay calm, speech stands out.
            var height = max(0.001f, level * level * (size.height - bar))
            if (i == 0) height *= 1f - shift
            val slot = i - shift
            val x = right - slot * step
            // The extra bar beyond the left edge only exists while gliding out of view.
            if (i == count && shift == 0f) continue
            val t = (slot / count).coerceIn(0f, 1f)
            val age = 1f - t * t * 0.85f
            val edge = smoothstep(min(x, size.width - x) / fade)
            // A bar that hit the ceiling turns red, so a clip is seen where it happened.
            val tone = if (index >= 0 && clipped(level)) clipColor else color
            drawLine(
                color = tone.copy(alpha = tone.alpha * age * edge * if (index >= 0) 1f else 0.35f),
                start = Offset(x, midY - height / 2),
                end = Offset(x, midY + height / 2),
                strokeWidth = bar,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * "Too loud" under the waveform once any level of this take has hit the ceiling. It stays lit, like a clip light on a
 * recorder, so a clip is not missed while looking away; a tap clears it. Leaves composition while hidden (1.31).
 */
@Composable
fun ClipWarning(take: Any, levels: () -> FloatArray, modifier: Modifier = Modifier) {
    var lit by remember(take) { mutableStateOf(false) }
    LaunchedEffect(take) {
        snapshotFlow { levels().lastOrNull() }.collect { if (it != null && clipped(it)) lit = true }
    }
    AnimatedVisibility(lit, modifier, enter = fadeIn(tween(CLIP_FADE_MS)), exit = fadeOut(tween(CLIP_FADE_MS))) {
        Text(
            text = stringResource(R.string.clip_warning),
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(RecordRed)
                .clickable { lit = false }
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/** 0 below 0 and 1 above 1, easing smoothly in between. */
private fun smoothstep(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c * (3 - 2 * c)
}
