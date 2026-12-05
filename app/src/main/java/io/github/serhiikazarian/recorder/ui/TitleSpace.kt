package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How much of the list's height stays empty above the title at the top of an upright list. */
private const val TITLE_SPACE = 0.27f

/** How far into the space a scroll must be headed for the title to go up to the top, not back down. */
private const val TITLE_SNAP = 0.5f

/** How briskly the list finishes the title's move once the finger is off; it never bounces. */
private const val TITLE_SETTLE_STIFFNESS = 1200f

/** How long the list slides a whole screenful up to its top, like a thumb's flick easing off. */
private const val SLIDE_MS = 600

/** How long the shortest slide there takes; ways in between take in between. */
private const val SLIDE_MIN_MS = 280

/** How long a list too far from its top to slide all the way takes to fade out, before its last screenful. */
private const val SLIDE_FADE_OUT_MS = 100

/** How far into that last screenful, 0 to 1, it is fully back in sight. */
private const val SLIDE_SEEN_AT = 0.5f

/**
 * Where a scroll that would stop [end] px down the list rests instead: the nearer end of the title's
 * [space], or null where it may stop by itself (at the top, or past the space).
 */
internal fun titleRest(end: Float, space: Float): Float? = when {
    end <= 0f || end >= space -> null
    end > space * TITLE_SNAP -> space
    else -> 0f
}

/**
 * The empty space above the title, [height] tall ([px]), and the [list] that scrolls through it. At the
 * top of the list the title sits low, so the rows start within the thumb's reach; scrolled up by the
 * space, the title is at the top of the screen.
 */
@Stable
internal class TitleSpace(val list: LazyListState, val height: Dp, val px: Int) {
    /** How far the list has scrolled into the space, or null once past it. */
    val scrolled: Int?
        get() = list.firstVisibleItemScrollOffset.takeIf { list.firstVisibleItemIndex == 0 && it < px }

    /** How much of the space is still in view above the title. */
    val left: Int
        get() = scrolled?.let { px - it } ?: 0

    /** How far the list can still scroll: no limit while its last row is out of view. */
    val room: Float
        get() {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return 0f
            if (last.index < info.totalItemsCount - 1) return Float.POSITIVE_INFINITY
            return max(0, last.offset + last.size + info.afterContentPadding - info.viewportEndOffset).toFloat()
        }

    /** How much of the list is in sight, 0 to 1: under 1 only while it comes back from afar ([showTop]). */
    var seen by mutableFloatStateOf(1f)
        private set

    /**
     * Brings the first rows back into view, the title staying at the top of the screen, sliding up as under a
     * thumb; at once when [still]; nothing while the title is in view, as the first rows are then too. Only
     * [nearTop] does it slide all the way. From further off it fades out, comes back a screenful from its top
     * and slides that: sliding a long way builds every row it passes, in several pushes, which "jumps or
     * stutters" (Serj, 2.47's `animateScrollToItem`).
     */
    suspend fun showTop(still: Boolean) {
        val first = list.firstVisibleItemIndex
        if (first == 0) return
        val offset = list.firstVisibleItemScrollOffset
        val near = nearTop(first, list.layoutInfo.visibleItemsInfo.size)
        val fade = tween<Float>(SLIDE_FADE_OUT_MS, easing = EaseSteady)
        try {
            if (!still && !near) animate(1f, 0f, animationSpec = fade) { at, _ -> seen = at }
            list.scrollToItem(0, px)
            if (still) return
            // Its old first row, seen from the top, tells how far down it was; it goes back there to slide.
            val way = list.layoutInfo.visibleItemsInfo.find { near && it.index == first }?.let { it.offset + offset }
            if (way == null) seen = 0f
            slideUp(way ?: list.layoutInfo.viewportSize.height, veiled = way == null)
        } finally {
            seen = 1f
        }
    }

    /** Puts the list [way] px below its top and, before a frame is drawn, slides it up; [veiled], fading in. */
    private suspend fun slideUp(way: Int, veiled: Boolean) = list.scroll {
        val whole = scrollBy(way.toFloat())
        if (whole <= 0f) return@scroll
        var left = whole
        val ms = slideMs(whole, list.layoutInfo.viewportSize.height)
        animate(whole, 0f, animationSpec = tween(ms, easing = EaseOutSoft)) { at, _ ->
            scrollBy(at - left)
            left = at
            if (veiled) seen = ((1f - at / whole) / SLIDE_SEEN_AT).coerceAtMost(1f)
        }
    }
}

/** Shows the list as much as it is in sight while it comes back from afar ([TitleSpace.showTop]). */
internal fun Modifier.seenAs(title: TitleSpace): Modifier = graphicsLayer { alpha = title.seen }

/**
 * Whether a list whose first row in view is its row number [first], with [shown] rows in view, is near enough
 * to its top to slide all the way there: within about half a screenful.
 */
internal fun nearTop(first: Int, shown: Int): Boolean = first <= shown / 2

/** How long the list slides [way] px up to its top on a screen [screen] px tall: longer for a longer way. */
internal fun slideMs(way: Float, screen: Int): Int {
    val share = (way / screen.coerceAtLeast(1)).coerceIn(0f, 1f)
    return (SLIDE_MIN_MS + (SLIDE_MS - SLIDE_MIN_MS) * share).roundToInt()
}

/** The title's space for a list [width] by [height]: a part of an upright list's height, none of a wide one's. */
@Composable
internal fun rememberTitleSpace(width: Dp, height: Dp): TitleSpace {
    val list = rememberLazyListState()
    val space = if (height > width) height * TITLE_SPACE else 0.dp
    val px = with(LocalDensity.current) { space.roundToPx() }
    return remember(list, space, px) { TitleSpace(list, space, px) }
}

/**
 * The list's own fling, except that the title never rests part-way through its space: let go there, the
 * scroll goes straight on to the nearer end, and a fling that dies there is finished the same way.
 */
@Composable
internal fun rememberTitleSnap(title: TitleSpace): FlingBehavior {
    val fling = ScrollableDefaults.flingBehavior()
    val decay = rememberSplineBasedDecay<Float>()
    return remember(title, fling, decay) { TitleSnap(title, fling, decay) }
}

private class TitleSnap(
    private val title: TitleSpace,
    private val fling: FlingBehavior,
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        var velocity = initialVelocity
        // Let go outside the space, or headed out of it: the list flings as usual first.
        if (rest(velocity) == null) velocity = with(fling) { performFling(velocity) }
        val from = title.scrolled?.toFloat() ?: return velocity
        val to = rest(velocity) ?: return velocity
        var at = from
        AnimationState(from, velocity).animateTo(to, spring(stiffness = TITLE_SETTLE_STIFFNESS)) {
            // Never past the end it is going to, however fast it was let go.
            val next = value.coerceIn(min(from, to), max(from, to))
            val moved = scrollBy(next - at)
            // Stops there, or where the list itself ends.
            if (next == to || abs(next - at - moved) > 0.5f) cancelAnimation()
            at = next
        }
        return 0f
    }

    /** Where the list, let go now at [velocity] px a second, must rest; null if it may stop by itself. */
    private fun rest(velocity: Float): Float? {
        val at = title.scrolled ?: return null
        // A short list ends before the space does: then its end is the far end.
        return titleRest(at + decay.calculateTargetValue(0f, velocity), min(title.px.toFloat(), at + title.room))
    }
}
