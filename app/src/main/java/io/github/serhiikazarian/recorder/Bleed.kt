package io.github.serhiikazarian.recorder

import kotlin.math.abs
import kotlin.math.sqrt

/*
 * The speaker's sound in an overdub's voice. While the backing plays on the speaker the microphone hears it too: a
 * thinner, harsher copy of the original under the voice, which raising the voice would raise with it. The backing is
 * known sample for sample, so that copy is worked out (how late it came, and how the speaker and the air changed it)
 * and taken back out of the voice, so the original mixed in is heard as itself (2.70). Pure, so tests can run it.
 */

/** How far either way, in frames, the copy may lie from where the clocks put the backing: 10 ms at 48 kHz. */
private const val LAG_RANGE = 480

/** How many frames of the backing make one sample of the copy: 1 ms at 48 kHz, the speaker's own ring... */
private const val BLEED_TAPS = 48

/**
 * ...of which these lie past its strongest moment, in backing not yet heard, room for the clocks to be a little off;
 * the rest reach back into what was played before, still ringing.
 */
private const val TAPS_BEFORE = 8

/** Frames of backing kept at either end of a stretch of voice, room for any lag and tap. */
internal const val BLEED_MARGIN = LAG_RANGE + BLEED_TAPS

/** Below this likeness between the voice and the backing there is no copy to speak of: headphones. */
private const val MIN_LIKENESS = 0.05

/** Keeps the working out steady where the backing has little in some pitches. */
private const val RIDGE = 1e-3

/** At most how many stretches the copy's lag is looked for in: the costliest step, and a few find it. */
private const val LAG_STRETCHES = 4

/** The speaker's copy in one channel of the voice: [taps] frames of the backing from [start] frames on, added up. */
internal class Bleed(private val start: Int, private val taps: FloatArray) {
    /** The copy under frame [f] of a stretch of voice whose backing, [BLEED_MARGIN] longer each end, is [reference]. */
    fun at(reference: FloatArray, f: Int): Float {
        val base = f + BLEED_MARGIN + start
        var sum = 0f
        for (t in taps.indices) sum += taps[t] * reference[base + t]
        return sum
    }
}

/** A stretch of one channel of the voice, -1..1, and the backing under it ([Backing.reference]). */
internal class Stretch(val voice: FloatArray, val reference: FloatArray)

/**
 * The speaker's copy in a channel of the voice, from [stretches] of it: where the voice is most like the backing, then
 * how the backing around there adds up to the voice, by least squares. Null when there is no copy to speak of.
 */
internal fun fitBleed(stretches: List<Stretch>): Bleed? {
    val start = strongestLag(stretches.spread(LAG_STRETCHES))?.let { it + TAPS_BEFORE - BLEED_TAPS } ?: return null
    val auto = DoubleArray(BLEED_TAPS)
    val cross = DoubleArray(BLEED_TAPS)
    for (s in stretches) {
        for (n in s.voice.indices) {
            val base = n + BLEED_MARGIN + start
            val first = s.reference[base]
            for (t in 0 until BLEED_TAPS) {
                cross[t] += s.voice[n] * s.reference[base + t]
                auto[t] += first * s.reference[base + t]
            }
        }
    }
    return Bleed(start, solve(BLEED_TAPS, { i, j -> auto[abs(i - j)] * (if (i == j) 1 + RIDGE else 1.0) }, cross))
}

/** The lag, in frames, at which the voice is most like the backing; null when it is hardly like it at all. */
private fun strongestLag(stretches: List<Stretch>): Int? {
    val likeness = DoubleArray(2 * LAG_RANGE + 1)
    var voicePower = 0.0
    var backingPower = 0.0
    for (s in stretches) {
        for (n in s.voice.indices) {
            val v = s.voice[n]
            val r = s.reference[n + BLEED_MARGIN]
            voicePower += v * v
            backingPower += r * r
            val from = n + BLEED_MARGIN - LAG_RANGE
            for (k in likeness.indices) likeness[k] += v * s.reference[from + k]
        }
    }
    val best = likeness.indices.maxBy { abs(likeness[it]) }
    if (abs(likeness[best]) < MIN_LIKENESS * sqrt(voicePower * backingPower) || voicePower == 0.0) return null
    return best - LAG_RANGE
}

/** Solves [size] equations, [a] times x = [b], symmetric and positive as least squares give, by elimination. */
private fun solve(size: Int, a: (Int, Int) -> Double, b: DoubleArray): FloatArray {
    val m = Array(size) { i -> DoubleArray(size + 1) { j -> if (j < size) a(i, j) else b[i] } }
    for (p in 0 until size) {
        for (i in p + 1 until size) {
            val f = m[i][p] / m[p][p]
            for (j in p..size) m[i][j] -= f * m[p][j]
        }
    }
    val x = DoubleArray(size)
    for (i in size - 1 downTo 0) {
        var s = m[i][size]
        for (j in i + 1 until size) s -= m[i][j] * x[j]
        x[i] = s / m[i][i]
    }
    return FloatArray(size) { x[it].toFloat() }
}
