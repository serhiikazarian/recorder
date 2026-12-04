package io.github.serhiikazarian.recorder

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** The longest any recording runs: there it stops and saves itself, so a forgotten recording stays safe to finish. */
const val MAX_RECORDING_MS = 5 * 60 * 60 * 1000L

/** The timed recording dial's longest choice, in minutes: the same 5 hours. */
const val MAX_TIMED_MINUTES = (MAX_RECORDING_MS / 60_000).toInt()

/** The dial's quick choices, in minutes; "Other" follows them. */
val PRESET_MINUTES = intArrayOf(1, 3, 5, 15, 30, 55)

/** Where the dial stops for 1, 3, 5, 15, 30, 55 minutes and Other, in degrees clockwise from 12 o'clock. */
val DIAL_STOPS = floatArrayOf(-150f, -100f, -50f, 0f, 50f, 100f, 150f)

/** The stop that turns the dial into a free timer. */
val OTHER_STOP = DIAL_STOPS.lastIndex

/** Turning the free timer one full round adds an hour: six degrees a minute, like a clock's minute hand. */
const val DEGREES_PER_MINUTE = 6f

/** Where the free timer starts, in minutes: an hour, the first round time past 55; the knob swings on to 12. */
const val OTHER_START_MINUTES = 60

/** How far the preset dial gives past its first and last stop before it holds. */
private const val STOP_OVERRUN = 24f

/** The angle of a point [dx], [dy] from the dial's centre (screen axes, y down), clockwise from 12 o'clock. */
fun dialAngle(dx: Float, dy: Float): Float = Math.toDegrees(atan2(dx, -dy).toDouble()).toFloat()

/** The shortest turn from [from] to [to], in degrees, -180 to 180: positive is clockwise. */
fun dialTurn(from: Float, to: Float): Float {
    var d = (to - from) % 360f
    if (d > 180f) d -= 360f
    if (d <= -180f) d += 360f
    return d
}

/** The stop nearest to [angle]. */
fun nearestStop(angle: Float): Int = DIAL_STOPS.indices.minBy { abs(DIAL_STOPS[it] - angle) }

/** The preset dial turned to [angle], held just past its first and last stop. */
fun presetAngle(angle: Float): Float =
    angle.coerceIn(DIAL_STOPS.first() - STOP_OVERRUN, DIAL_STOPS.last() + STOP_OVERRUN)

/** The free timer turned to [degrees] in all, held between 1 minute and 5 hours. */
fun freeAngle(degrees: Float): Float = degrees.coerceIn(DEGREES_PER_MINUTE, MAX_TIMED_MINUTES * DEGREES_PER_MINUTE)

/** The whole minutes the free timer shows at [degrees]. */
fun freeMinutes(degrees: Float): Int = (degrees / DEGREES_PER_MINUTE).roundToInt().coerceIn(1, MAX_TIMED_MINUTES)

/** How long a recording may still run before [limitMs], having captured [capturedMs]; never below zero. */
fun timeLeft(limitMs: Long, capturedMs: Long): Long = (limitMs - capturedMs).coerceAtLeast(0)

/**
 * Tells a quick second tap on the record button, which opens the timed recording dial, from a first tap,
 * which starts recording at once and never waits to see whether another tap follows.
 */
class SecondTap {
    private var startedAt: Long? = null

    /** The tap at [now] ms started a recording. */
    fun started(now: Long) {
        startedAt = now
    }

    /** Whether the tap at [now] ms came within [windowMs] of the one that started recording. Asks once. */
    fun isSecond(now: Long, windowMs: Long): Boolean {
        val first = startedAt ?: return false
        startedAt = null
        return now - first in 0..windowMs
    }
}
