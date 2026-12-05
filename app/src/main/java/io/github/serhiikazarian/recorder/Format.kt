package io.github.serhiikazarian.recorder

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import kotlin.math.log10

/** The waveform's floor: anything this far below full scale draws as silence. The phone lifts speech near the top. */
const val SPEECH_FLOOR_DB = -48f

/** Music mode's floor: without the phone's automatic volume, music comes in 20-30 dB lower, so it reaches deeper. */
const val MUSIC_FLOOR_DB = -72f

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

/** Maps a 16-bit peak amplitude to 0..1 on a decibel scale, [floorDb] and below being silence. */
fun levelFromAmplitude(amplitude: Int, floorDb: Float = SPEECH_FLOOR_DB): Float {
    if (amplitude <= 0) return 0f
    val db = 20f * log10(amplitude / 32767f)
    return ((db - floorDb) / -floorDb).coerceIn(0f, 1f)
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
