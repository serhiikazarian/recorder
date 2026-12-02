package io.github.serhiikazarian.recorder

import kotlin.math.log10

/**
 * `00:42`, or `1:02:42` from an hour up. Always Latin digits, whatever the phone's language,
 * and cheap enough to call ten times a second (it runs for the big timer and the pill).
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

/**
 * The time for the status-bar pill: always minutes and seconds (`07:05`, `75:12`), so the text
 * keeps the same length past the hour, and every digit is a MATHEMATICAL MONOSPACE DIGIT
 * (U+1D7F6..U+1D7FF), so `11:11` is exactly as wide as `00:00`. The pill sizes itself to its
 * text, and the system font's ordinary digits have different widths, which made it twitch
 * every second.
 */
fun formatPillClock(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    val m = totalSeconds / 60
    val s = totalSeconds % 60
    val plain = buildString(6) {
        appendTwoDigits(m).append(':')
        appendTwoDigits(s)
    }
    return buildString(plain.length * 2) {
        for (c in plain) {
            if (c in '0'..'9') appendCodePoint(MONOSPACE_ZERO + (c - '0')) else append(c)
        }
    }
}

private const val MONOSPACE_ZERO = 0x1D7F6

/** Tenths-of-a-second digit for the big timer. */
fun tenths(ms: Long): Int = ((ms.coerceAtLeast(0) % 1000) / 100).toInt()

/** Maps a 16-bit peak amplitude to 0..1 on a decibel scale (-48 dB and below is silence). */
fun levelFromAmplitude(amplitude: Int): Float {
    if (amplitude <= 0) return 0f
    val db = 20f * log10(amplitude / 32767f)
    return ((db + 48f) / 48f).coerceIn(0f, 1f)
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

