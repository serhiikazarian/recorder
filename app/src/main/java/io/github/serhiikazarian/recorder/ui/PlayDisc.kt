package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R

/** How long the play disc's new icon waits before it fades in. */
private const val ICON_IN_DELAY_MS = 40

/** How fast the play disc turns red and back. */
private const val DISC_LIGHT_MS = 280

/** How far the play disc shrinks in the middle of its change between play and pause (0.08 = by 8%). */
private const val DISC_DIP = 0.08f

/** Once the backing has ended, the full orange breathes down to this and back (1 = opaque). */
private const val FULL_PULSE_LOW = 0.45f

/** How long the full orange takes each way, the pace of the RECORDING label's pulse. */
private const val FULL_PULSE_MS = 900

internal enum class Disc { PlayPause, Overdub, Unchecked, Checked }

/**
 * The round disc at the start of a card. It turns glossy red when [lit]: its recording is the
 * current one, or, in selection mode, it is checked (a check box that turns red with a white tick).
 * Its play sign turns into the pause sign and back with [playing], the disc dipping in a touch on the way.
 * During an overdub, orange rises in it in waves as the backing plays ([fill]) and breathes once it has ended.
 * It takes its own presses ([taps]), so that they show as a shade round it and not across the card.
 */
@Composable
internal fun PlayDisc(disc: Disc, playing: Boolean, lit: Boolean, fill: BackingFill, taps: Modifier) {
    val toPause by animateFloatAsState(if (playing) 1f else 0f, spring(ICON_DAMPING, ICON_STIFFNESS), label = "toPause")
    val red by animateFloatAsState(if (lit) 1f else 0f, tween(DISC_LIGHT_MS, easing = EaseOutSoft), label = "red")
    val orange = orangeAlpha(overdub = disc == Disc.Overdub, fill)
    val still = reduceMotion()
    val plain = MaterialTheme.colorScheme.surfaceContainerHighest
    val tint by animateColorAsState(
        if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        tween(DISC_LIGHT_MS),
        label = "tint",
    )
    Box(
        Modifier
            .size(52.dp)
            .then(taps)
            .graphicsLayer {
                // Smallest half-way through the change; the spring's overshoot swells it a touch after.
                val scale = 1f - DISC_DIP * 4f * toPause * (1f - toPause)
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .drawBehind {
                drawRect(plain)
                if (red > 0f) drawRect(glossyRed(size.height), alpha = red)
                val shown = orange()
                if (shown > 0f) drawBackingFill(fill, shown, still)
                if (red > 0f) drawRect(sheen(size.width, size.height, 0.22f), alpha = red)
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = disc,
            transitionSpec = { iconPopIn(ICON_IN_DELAY_MS).togetherWith(iconPopOut()) },
            label = "discIcon",
        ) { shown ->
            when (shown) {
                Disc.Unchecked -> Box(
                    Modifier
                        .size(24.dp)
                        .border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                )

                Disc.PlayPause -> PlayPauseGlyph(toPause.coerceIn(0f, 1f), tint, Modifier.size(26.dp))

                else -> Icon(
                    painter = painterResource(if (shown == Disc.Checked) R.drawable.ic_check else R.drawable.ic_mic),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

/**
 * How strongly the disc's orange [fill] shows, read as it is drawn: fading in while [overdub] and out after,
 * and breathing once the backing has ended.
 */
@Composable
private fun orangeAlpha(overdub: Boolean, fill: BackingFill): () -> Float {
    val orange by animateFloatAsState(
        if (overdub) 1f else 0f,
        tween(DISC_LIGHT_MS, easing = EaseOutSoft),
        label = "orange",
    )
    val full by remember(fill) { derivedStateOf { fill.level >= 1f } }
    val breath = if (overdub && full && !reduceMotion()) {
        rememberInfiniteTransition(label = "full").animateFloat(
            initialValue = 1f,
            targetValue = FULL_PULSE_LOW,
            animationSpec = infiniteRepeatable(tween(FULL_PULSE_MS, easing = EaseInOutSoft), RepeatMode.Reverse),
            label = "full",
        )
    } else {
        null
    }
    return { orange * (breath?.value ?: 1f) }
}
