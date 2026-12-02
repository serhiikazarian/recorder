package io.github.serhiikazarian.recorder

import kotlin.math.log10

/** `00:42`, or `1:02:42` from an hour up. */
fun formatClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0) / 1000)
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** Tenths-of-a-second digit for the big timer. */
fun tenths(ms: Long): Int = ((ms.coerceAtLeast(0) % 1000) / 100).toInt()

/** Maps a 16-bit peak amplitude to 0..1 on a decibel scale (-48 dB and below is silence). */
fun levelFromAmplitude(amplitude: Int): Float {
    if (amplitude <= 0) return 0f
    val db = 20f * log10(amplitude / 32767f)
    return ((db + 48f) / 48f).coerceIn(0f, 1f)
}
