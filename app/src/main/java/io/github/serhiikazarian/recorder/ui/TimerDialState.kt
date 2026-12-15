package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.serhiikazarian.recorder.DEGREES_PER_MINUTE
import io.github.serhiikazarian.recorder.DIAL_STOPS
import io.github.serhiikazarian.recorder.OTHER_START_MINUTES
import io.github.serhiikazarian.recorder.OTHER_STOP
import io.github.serhiikazarian.recorder.PRESET_MINUTES
import io.github.serhiikazarian.recorder.atDialEnd
import io.github.serhiikazarian.recorder.freeAngle
import io.github.serhiikazarian.recorder.heldMinute
import io.github.serhiikazarian.recorder.heldStop
import io.github.serhiikazarian.recorder.presetAngle

/** How springy the knob settles on a stop (1 = no bounce). */
internal const val DIAL_SETTLE_DAMPING = 1f

/** How briskly the knob clicks over to a stop and settles there. */
internal const val DIAL_SETTLE_STIFFNESS = 900f

/** How far the knob leans after the finger while it sits in a stop, as a share of the finger's turn. */
private const val LEAN = 0.2f

/** How far back the knob starts as the dial opens, to swing into place, in degrees. */
private const val WIND_IN = 40f

/** How springy the opening swing is (1 = no bounce). */
private const val WIND_DAMPING = 0.6f

/** How briskly the opening swing goes. */
private const val WIND_STIFFNESS = 110f

/** How fast the knob is knocked on past an end when a finger pushes it there, in degrees a second: a tiny bounce. */
private const val LIMIT_KICK = 70f

/** How springy the knob comes back from that knock (1 = no bounce). */
private const val LIMIT_DAMPING = 0.45f

/** How briskly it comes back. */
private const val LIMIT_STIFFNESS = 700f

/** Where the dial opens: 5 minutes. */
private const val FIRST_STOP = 2

/**
 * What the dial is set to: a quick choice (1 to 55 minutes) or, once turned to Other, a free timer
 * of up to 5 hours. Saved, so turning the phone keeps it.
 */
@Stable
class TimerDialState(
    private val stopState: MutableIntState,
    private val freeState: MutableState<Boolean>,
    private val minutesState: MutableIntState,
) {
    /** The stop the knob sits in. */
    var stop by stopState
        private set

    /** Turned past the quick choices: the knob sets any time, a minute a click. */
    var free by freeState
        private set

    /** The free timer's minutes. */
    var otherMinutes by minutesState
        private set

    /** The knob's turn in degrees clockwise from 12 o'clock; the free timer's grows with its minutes. */
    val angle = Animatable(restingAngle())

    /** Where a finger has turned the knob to; the knob follows. */
    private var target = angle.value

    /** The finger is pushing the dial on an end: 1 minute, or the free timer's 5 hours. */
    private var atLimit = false

    /** The chosen time, in minutes; null while the pointer is at Other and not yet let go. */
    val minutes: Int? get() = when {
        free -> otherMinutes
        stop == OTHER_STOP -> null
        else -> PRESET_MINUTES[stop]
    }

    private fun restingAngle() = if (free) otherMinutes * DEGREES_PER_MINUTE else DIAL_STOPS[stop]

    /** Swings in from a little way back as the dial opens. */
    suspend fun windIn() {
        angle.snapTo(restingAngle() - WIND_IN)
        angle.animateTo(restingAngle(), spring(WIND_DAMPING, WIND_STIFFNESS))
    }

    /**
     * A finger turned the knob by [degrees]; one tick for each stop or minute it clicks to. Among the quick choices
     * the knob sits in its stop, only leans after the finger, and clicks over to the next; the free timer follows the
     * finger. Pushed on an end, 1 minute or 5 hours, it knocks once, a touch past and back.
     */
    suspend fun turn(degrees: Float, feel: DialFeel) {
        val pushed = atDialEnd(free, atLimit, target + degrees)
        val knock = pushed && !atLimit
        atLimit = pushed
        if (free) {
            target = freeAngle(target + degrees)
            val now = heldMinute(otherMinutes, target)
            if (now != otherMinutes) feel.tick()
            otherMinutes = now
        } else {
            target = presetAngle(target + degrees)
            val now = heldStop(stop, target)
            if (now != stop) feel.tick()
            stop = now
        }
        if (knock) feel.limit()
        val to = if (free) target else DIAL_STOPS[stop] + (target - DIAL_STOPS[stop]) * LEAN
        when {
            knock && feel.bounce -> {
                val kick = if (degrees < 0) -LIMIT_KICK else LIMIT_KICK
                angle.animateTo(to, spring(LIMIT_DAMPING, LIMIT_STIFFNESS), initialVelocity = kick)
            }
            // Pushing on, the knob stays put and the knock plays out.
            pushed && !knock -> Unit
            free -> angle.snapTo(to)
            else -> angle.animateTo(to, spring(DIAL_SETTLE_DAMPING, DIAL_SETTLE_STIFFNESS))
        }
    }

    /** Let go: the knob settles on the nearest stop or minute. */
    suspend fun release() = settle(stop)

    /** Settles on [index]; reaching Other turns the dial into the free timer. */
    suspend fun settle(index: Int) {
        if (!free) {
            stop = index
            if (index == OTHER_STOP) {
                free = true
                otherMinutes = OTHER_START_MINUTES
            }
        }
        target = restingAngle()
        angle.animateTo(target, spring(DIAL_SETTLE_DAMPING, DIAL_SETTLE_STIFFNESS))
    }

    /** The finger came down: the turn counts from the knob's stop, or, as a free timer, from where it is caught. */
    suspend fun hold() {
        atLimit = false
        if (free) angle.stop()
        target = if (free) angle.value else restingAngle()
    }
}

/** What a turn of the dial feels like: a [tick] per stop or minute, a firmer [limit] at an end, and its [bounce]. */
class DialFeel(val tick: () -> Unit, val limit: () -> Unit, val bounce: Boolean)

/** A dial at 5 minutes, or, given [otherMinutes], already turned to Other and set to that. */
@Composable
fun rememberTimerDial(otherMinutes: Int? = null): TimerDialState {
    val stop = rememberSaveable { mutableIntStateOf(if (otherMinutes != null) OTHER_STOP else FIRST_STOP) }
    val free = rememberSaveable { mutableStateOf(otherMinutes != null) }
    val minutes = rememberSaveable { mutableIntStateOf(otherMinutes ?: OTHER_START_MINUTES) }
    return remember(stop, free, minutes) { TimerDialState(stop, free, minutes) }
}
