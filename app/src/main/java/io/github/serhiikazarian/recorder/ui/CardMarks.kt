package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.SoundTag

/** How fast a small icon (loop, play disc) fades in as it pops up. */
private const val ICON_IN_MS = 160

/** How springy a small icon pops up (1 = no bounce). */
internal const val ICON_DAMPING = 0.6f

/** How briskly a small icon pops up. */
internal const val ICON_STIFFNESS = 600f

/** How fast a small icon fades and shrinks away. */
private const val ICON_OUT_MS = 100

/** How small a small icon is as it pops up, and as it shrinks away. */
private const val ICON_POP_SCALE = 0.6f

/** How bouncy a new bookmark is as it drops in beside the name (1 = no bounce). */
private const val BOOKMARK_DAMPING = 0.4f

/** How briskly a new bookmark drops in. */
private const val BOOKMARK_STIFFNESS = 500f

/** How small a new bookmark starts, before it grows to full size. */
private const val BOOKMARK_START_SCALE = 0.4f

/** How long a removed bookmark takes to fade away, growing as it goes. */
private const val BOOKMARK_OUT_MS = 1_000

/** How big a removed bookmark grows by the time it has faded away. */
private const val BOOKMARK_OUT_SCALE = 1.3f

/** How quickly a removed bookmark turns see-through, so it reads as going away from the start. */
private const val BOOKMARK_GHOST_MS = 120

/** How see-through it turns at once, before fading out the rest of the way (1 = opaque). */
private const val BOOKMARK_GHOST_ALPHA = 0.3f

/** The space before each mark after a recording's length ("wav", "odb"). */
private val MarkGap = 8.dp

/** How far a mark's faint glow spreads. */
private val MarkGlow = 6.dp

/** How strong a mark's glow is (1 = its full colour). */
private const val MARK_GLOW_ALPHA = 0.55f

/**
 * A small word after a recording's length, the orange "wav" or its tag (cyan "odb", pink "vox", "mus"...),
 * with a faint glow of its colour. Tags show only while ⋮ > Categories is open.
 */
@Composable
internal fun Mark(text: Int, color: Color, modifier: Modifier) {
    val glow = with(LocalDensity.current) { MarkGlow.toPx() }
    Text(
        text = stringResource(text),
        color = color,
        style = SmallType.copy(
            fontWeight = FontWeight.Medium,
            shadow = Shadow(color.copy(alpha = MARK_GLOW_ALPHA), Offset.Zero, glow),
        ),
        maxLines = 1,
        modifier = modifier.padding(start = MarkGap),
    )
}

/** A tag's colour: an overdub's cyan, what a recording sounds like pink. */
internal val SoundTag.color: Color
    @Composable get() = if (this == SoundTag.OVERDUB) MaterialTheme.colorScheme.tertiary else HeardPink

/** A category's name on its chip: a whole word (Serj: "full words ... з маленьких літер"), an overdub's овердаб. */
internal val SoundTag.word: Int
    get() = when (this) {
        SoundTag.VOICE -> R.string.category_voice
        SoundTag.MUSIC -> R.string.category_music
        SoundTag.NOISE -> R.string.category_noise
        SoundTag.SILENCE -> R.string.category_silence
        SoundTag.OVERDUB -> R.string.category_overdub
    }

/** The three letters for what a recording sounds like. */
internal val SoundTag.mark: Int
    get() = when (this) {
        SoundTag.VOICE -> R.string.heard_voice
        SoundTag.MUSIC -> R.string.heard_music
        SoundTag.NOISE -> R.string.heard_noise
        SoundTag.SILENCE -> R.string.heard_silence
        SoundTag.OVERDUB -> R.string.overdub_mark
    }

/**
 * The yellow bookmark beside a bookmarked recording's name. A new one drops in from above, bouncing as it
 * lands and growing from small; a removed one grows a little as it fades away. Like the loop sign, it
 * appears and leaves in place rather than sliding the name aside.
 */
@Composable
internal fun BookmarkMark(bookmarked: Boolean) {
    AnimatedVisibility(
        visible = bookmarked,
        enter = fadeIn(tween(ICON_IN_MS)) +
            slideInVertically(spring(BOOKMARK_DAMPING, BOOKMARK_STIFFNESS)) { -it } +
            scaleIn(spring(BOOKMARK_DAMPING, BOOKMARK_STIFFNESS), initialScale = BOOKMARK_START_SCALE),
        // A removed one turns faint at once, then swells a little as it fades away.
        exit = fadeOut(ghostThenGone()) +
            scaleOut(tween(BOOKMARK_OUT_MS, easing = EaseOutSoft), targetScale = BOOKMARK_OUT_SCALE),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_bookmark),
            contentDescription = stringResource(R.string.bookmarked),
            tint = BookmarkYellow,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(16.dp),
        )
    }
}

/** Drops to a faint ghost almost at once, then fades out the rest of the way while it grows. */
private fun ghostThenGone() = keyframes {
    durationMillis = BOOKMARK_OUT_MS
    1f at 0 using EaseOutSoft
    BOOKMARK_GHOST_ALPHA at BOOKMARK_GHOST_MS using EaseSteady
}

/** A small icon popping up in place, after [delayMs]: fading in and springing up from small. */
internal fun iconPopIn(delayMs: Int = 0) =
    fadeIn(tween(ICON_IN_MS, delayMs)) + scaleIn(spring(ICON_DAMPING, ICON_STIFFNESS), initialScale = ICON_POP_SCALE)

/** A small icon fading and shrinking away in place. */
internal fun iconPopOut() = fadeOut(tween(ICON_OUT_MS)) + scaleOut(tween(ICON_OUT_MS), targetScale = ICON_POP_SCALE)
