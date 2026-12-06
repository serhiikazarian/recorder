package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** The most the list lifts past its end, however far the finger pulls. */
private val MaxLift = 48.dp

/** How much of the finger's first pull past the end the list follows; less and less as it nears [MaxLift]. */
private const val LIFT_FOLLOW = 0.5f

/** How briskly it springs back; critically damped, so it settles without a wobble. */
private const val LIFT_STIFFNESS = Spring.StiffnessMediumLow

/**
 * Where the list, lifted [lift] px past its end (0 or less), comes to with a further [pull] px (less than 0): ever
 * harder to pull, never past [max] px (Serj, 2.97: "поднять треки just a little bit").
 */
internal fun liftBy(lift: Float, pull: Float, max: Float): Float =
    (lift + pull * LIFT_FOLLOW * (1 - abs(lift) / max)).coerceAtLeast(-max)

/**
 * The list's end answering the finger: dragged on past its last row it lifts a little, against a growing pull, and
 * springs back once let go; a fling that runs into the end lifts it a touch the same way. A pull that starts it ticks
 * once (Serj, 2.97). Read [lift] where the list is drawn. In place of Android's stretch; the top has the title's space.
 */
internal class ListLift(private val max: Float, private val haptics: HapticFeedback) : NestedScrollConnection {
    /** How far up the list is lifted now, in px: 0 or less. */
    var lift by mutableFloatStateOf(0f)
        private set

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // Lifted, a move back down lowers the list before it scrolls.
        if (lift == 0f || available.y <= 0f) return Offset.Zero
        val before = lift
        lift = minOf(0f, lift + available.y)
        return Offset(0f, lift - before)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
        if (lift == 0f) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        lift = liftBy(lift, available.y, max)
        return available
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (lift == 0f) return Velocity.Zero
        settle(available.y)
        return available
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (available.y >= 0f) return Velocity.Zero
        settle(available.y)
        return available
    }

    /** Springs back from where it is, leaving at [velocity] px a second: past the end first, if headed that way. */
    private suspend fun settle(velocity: Float) {
        AnimationState(lift, velocity).animateTo(0f, spring(dampingRatio = 1f, stiffness = LIFT_STIFFNESS)) {
            lift = value.coerceIn(-max, 0f)
        }
        lift = 0f
    }
}

/** The list's [ListLift]; none under reduced motion, where the list just stops at its end. */
@Composable
internal fun rememberListLift(): ListLift? {
    val max = with(LocalDensity.current) { MaxLift.toPx() }
    val reduce = reduceMotion()
    val haptics = LocalHapticFeedback.current
    return remember(max, reduce, haptics) { if (reduce) null else ListLift(max, haptics) }
}

/** The list, answering its end with [lift] (none: as it is). */
internal fun Modifier.liftWith(lift: ListLift?): Modifier =
    if (lift == null) this else nestedScroll(lift).graphicsLayer { translationY = lift.lift }
