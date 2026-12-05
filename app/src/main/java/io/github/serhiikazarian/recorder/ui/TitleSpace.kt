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
import androidx.compose.runtime.remember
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

/** How long the list's slide up to its top takes before any way is counted: its push and its coming to rest. */
private const val SLIDE_BASE_MS = 320

/**
 * How much longer it takes for each row on the way. On [EaseSlide] it then passes, at its fastest, about 100
 * rows a second, a hard fling's pace: under one new row to build a frame, which the list keeps up with.
 */
private const val SLIDE_ROW_MS = 22

/** How long the longest slide takes: from some 75 rows down. From further down it has to pass rows faster. */
private const val SLIDE_MAX_MS = 2_000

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

    /**
     * Brings the first rows back into view, the title staying at the top of the screen, in one eased slide up
     * from however far down, as under a thumb; at once when [still]; nothing while the title is in view, as the
     * first rows are then too. Rows out of view are guessed as tall as those in view, and every frame moves its
     * share of the way left as it reads now, so the guess comes true by the end without a jump. 2.56 faded out
     * from afar instead, to dodge `animateScrollToItem`'s pushes (2.47, "jumps or stutters"); Serj wants one
     * slide, "no jarring fades" (2.58). A long way takes its time ([slideMs]) on a curve with a low top speed
     * ([EaseSlide]): what stutters is building several rows in one frame (2.59).
     */
    suspend fun showTop(still: Boolean) {
        if (list.firstVisibleItemIndex == 0) return
        if (still) return list.scrollToItem(0, px)
        val row = list.layoutInfo.run { visibleItemsInfo.map { it.size }.average().toFloat() + mainAxisItemSpacing }
        list.scroll {
            var before = 1f
            val ms = slideMs(rows = wayUp(row) / row)
            animate(1f, 0f, animationSpec = tween(ms, easing = EaseSlide)) { left, _ ->
                scrollBy(-slideStep(wayUp(row), left, before))
                before = left
                // A guess too long carries it into the title's space: straight back to its edge, before a frame.
                val over = px - list.firstVisibleItemScrollOffset
                if (list.firstVisibleItemIndex == 0 && over > 0) scrollBy(over.toFloat())
            }
        }
        // By the end the way is read, not guessed: this moves it a pixel or two at most.
        list.scrollToItem(0, px)
    }

    /** How far the list is below its top: exact once its first row is in view, else [row] px a row above. */
    private fun wayUp(row: Float): Float {
        val first = list.firstVisibleItemIndex
        val offset = list.firstVisibleItemScrollOffset.toFloat()
        // The first row is the title's space plus about a row: the space is where it stops.
        return if (first == 0) offset - px else first * row + offset
    }
}

/**
 * How far to slide this frame, the [way] to the top as it reads now, when the share of the slide still left
 * eases from [before] to [left]: all of it at the end, nothing once there.
 */
internal fun slideStep(way: Float, left: Float, before: Float): Float =
    if (before <= 0f) 0f else way * (1f - left / before)

/** How long the list slides up to its top past [rows] rows: the same time more for each row, up to the longest. */
internal fun slideMs(rows: Float): Int =
    (SLIDE_BASE_MS + SLIDE_ROW_MS * max(rows, 0f)).roundToInt().coerceAtMost(SLIDE_MAX_MS)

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
