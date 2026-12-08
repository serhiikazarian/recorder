package io.github.serhiikazarian.recorder

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * `00:42`, or `1:02:42` from an hour up. Always Latin digits, whatever the phone's language,
 * and cheap enough to call on every tick of the big timer.
 */
fun formatClock(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return buildString(10) {
        if (h > 0) append(h).append(':')
        appendTwoDigits(m).append(':')
        appendTwoDigits(s)
    }
}

private fun StringBuilder.appendTwoDigits(value: Long): StringBuilder {
    if (value < 10) append('0')
    return append(value)
}

/** How a new recording is named: when it began, the same in every language. */
private val TAKE_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.US)

/** The name a recording made at [atMs] gets: its date and time. */
fun takeName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone).format(TAKE_NAME)

/** When a recording named as [takeName] names it began (" (1)" or more may follow); null for another name. */
fun takeTime(name: String, zone: ZoneId = ZoneId.systemDefault()): Long? = try {
    LocalDateTime.parse(name.take(TAKE_NAME_LENGTH), TAKE_NAME).atZone(zone).toInstant().toEpochMilli()
} catch (e: DateTimeParseException) {
    null
}

/** Characters in a [takeName]: `2026-12-07 21.05`. */
private const val TAKE_NAME_LENGTH = 16

/** The local calendar day of [ms] as a day number, so two times compare by day and "yesterday" is one less. */
fun epochDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

/** Playback speeds the speed button steps through, in order; it wraps back to the first. */
val SPEEDS = floatArrayOf(1f, 1.3f, 1.5f, 2f)

/** The speed after [current] on the speed button; an unknown one starts over at normal speed. */
fun nextSpeed(current: Float): Float {
    val at = SPEEDS.indexOfFirst { it == current }
    return if (at < 0) 1f else SPEEDS[(at + 1) % SPEEDS.size]
}

/** "1×", "1.3×", "2×": no trailing zeros, always a dot, whatever the phone's language. */
fun formatSpeed(speed: Float): String {
    val rounded = BigDecimal(speed.toDouble()).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
    return rounded.toPlainString() + "×"
}

/**
 * The waveform's history with [level] added at the end, keeping at most [max] values.
 * Always a new array: the screen notices a change by the array being a different one.
 */
fun appendLevel(old: FloatArray, level: Float, max: Int): FloatArray {
    val keep = minOf(old.size, max - 1).coerceAtLeast(0)
    val next = FloatArray(keep + 1)
    old.copyInto(next, 0, old.size - keep, old.size)
    next[keep] = level
    return next
}

/**
 * [old] with [steps] levels added that glide from its last level to [level]: one level read [steps] times slower,
 * drawn as a legato line (Serj), each step [appendLevel]'s.
 */
fun appendLegato(old: FloatArray, level: Float, steps: Int, max: Int): FloatArray {
    val from = old.lastOrNull() ?: level
    var next = old
    for (step in 1..steps) {
        val t = step.toFloat() / steps
        next = appendLevel(next, from + (level - from) * t * t * (3 - 2 * t), max)
    }
    return next
}

/**
 * [levels] rising from [floor] of their height at the oldest to their full height over the newest [bars]: the strip
 * the screen opens on mid-take, one crescendo from the left into the live part (Serj).
 */
fun crescendo(levels: FloatArray, bars: Int, floor: Float): FloatArray {
    val last = levels.size - 1
    return FloatArray(levels.size) { i ->
        val t = (1f - (last - i).toFloat() / bars).coerceIn(0f, 1f)
        levels[i] * (floor + (1 - floor) * t * t * (3 - 2 * t))
    }
}
