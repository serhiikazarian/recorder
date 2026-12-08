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

/**
 * Where the dial stops for 1, 3, 5, 15, 30, 55 minutes and Other, in degrees clockwise from 12 o'clock: all in the
 * top half, the only half of the dial that shows.
 */
val DIAL_STOPS = floatArrayOf(-72f, -48f, -24f, 0f, 24f, 48f, 72f)

/** The stop that turns the dial into a free timer. */
val OTHER_STOP = DIAL_STOPS.lastIndex

/** Half a turn of the free timer adds an hour, so one sweep across the half dial does: three degrees a minute. */
const val DEGREES_PER_MINUTE = 3f

/** Where the free timer starts, in minutes: an hour, the first round time past 55. */
const val OTHER_START_MINUTES = 60

/** The shortest time between two clicks of the dial, so a fast sweep through the minutes ticks and does not buzz. */
private const val TICK_GAP_MS = 30L

/** How far the preset dial gives past its first and last stop before it holds. */
private const val STOP_OVERRUN = 12f

/** How far past halfway to the next stop the knob must be turned before it lets go of its own, in degrees. */
private const val STOP_HOLD = 3f

/** The same for the free timer's minutes, as a share of a minute. */
private const val MINUTE_HOLD = 0.2f

/** How far back from an end the dial must turn, in degrees, before a push on it is felt again. */
private const val LIMIT_LEAVE = DEGREES_PER_MINUTE

/** The free timer's ends, in degrees in all: 1 minute and 5 hours. */
const val FREE_LOW = DEGREES_PER_MINUTE
const val FREE_HIGH = MAX_TIMED_MINUTES * DEGREES_PER_MINUTE

/** The angle of a point [dx], [dy] from the dial's centre (screen axes, y down), clockwise from 12 o'clock. */
fun dialAngle(dx: Float, dy: Float): Float = Math.toDegrees(atan2(dx, -dy).toDouble()).toFloat()

/** The shortest turn from [from] to [to], in degrees, -180 to 180: positive is clockwise. */
fun dialTurn(from: Float, to: Float): Float {
    var d = (to - from) % 360f
    if (d > 180f) d -= 360f
    if (d <= -180f) d += 360f
    return d
}

/**
 * A finger's turn of [degrees] around the dial's centre, [reach] knob radii away from it. On the knob a small move
 * is a big angle, so the turn counts for less the nearer the middle: a sweep there turns no further than at the edge.
 */
fun calmTurn(degrees: Float, reach: Float): Float = degrees * reach.coerceIn(0f, 1f)

/** The stop nearest to [angle]. */
fun nearestStop(angle: Float): Int = DIAL_STOPS.indices.minBy { abs(DIAL_STOPS[it] - angle) }

/** The stop of a knob sitting in [current] and turned to [angle]: it holds until clearly past halfway to another. */
fun heldStop(current: Int, angle: Float): Int {
    val nearest = nearestStop(angle)
    val nearer = abs(angle - DIAL_STOPS[current]) - abs(angle - DIAL_STOPS[nearest])
    return if (nearer < 2 * STOP_HOLD) current else nearest
}

/** The preset dial turned to [angle], held just past its first and last stop. */
fun presetAngle(angle: Float): Float =
    angle.coerceIn(DIAL_STOPS.first() - STOP_OVERRUN, DIAL_STOPS.last() + STOP_OVERRUN)

/** The free timer turned to [degrees] in all, held between 1 minute and 5 hours. */
fun freeAngle(degrees: Float): Float = degrees.coerceIn(FREE_LOW, FREE_HIGH)

/**
 * Whether a finger turning the dial to [wanted] degrees pushes on an end, given whether it [was] already: the free
 * timer's 1 minute and 5 hours, or, among the quick choices, just past 1 minute. Once there it stays there until
 * turned back a minute, so a shaky finger does not knock again and again.
 */
fun atDialEnd(free: Boolean, was: Boolean, wanted: Float): Boolean {
    val leave = if (was) LIMIT_LEAVE else 0f
    val low = if (free) FREE_LOW else DIAL_STOPS.first() - STOP_OVERRUN
    return wanted < low + leave || (free && wanted > FREE_HIGH - leave)
}

/** The whole minutes the free timer shows at [degrees]. */
fun freeMinutes(degrees: Float): Int = (degrees / DEGREES_PER_MINUTE).roundToInt().coerceIn(1, MAX_TIMED_MINUTES)

/** The free timer's minutes at [degrees], showing [current]: they hold until clearly past halfway to the next. */
fun heldMinute(current: Int, degrees: Float): Int =
    if (abs(degrees / DEGREES_PER_MINUTE - current) < 0.5f + MINUTE_HOLD) current else freeMinutes(degrees)

/** Paces the dial's clicks under a fast finger: one at most every [TICK_GAP_MS]. */
class DialTicks {
    private var last = -TICK_GAP_MS

    /** Whether a click at [nowMs] may be felt; if so, it counts as the last one. */
    fun due(nowMs: Long): Boolean {
        if (nowMs - last < TICK_GAP_MS) return false
        last = nowMs
        return true
    }
}

/** How long a recording may still run before [limitMs], having captured [capturedMs]; never below zero. */
fun timeLeft(limitMs: Long, capturedMs: Long): Long = (limitMs - capturedMs).coerceAtLeast(0)
