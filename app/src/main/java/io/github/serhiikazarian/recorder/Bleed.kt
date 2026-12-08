package io.github.serhiikazarian.recorder

import kotlin.math.abs
import kotlin.math.sqrt

/*
 * The speaker's sound in an overdub's voice. While the backing plays on the speaker the microphone hears it too: a
 * thinner, harsher copy of the original under the voice, which raising the voice would raise with it. The backing is
 * known sample for sample, so that copy is worked out (how late it came, and how the speaker and the air changed it)
 * and taken back out of the voice, so the original mixed in is heard as itself (2.70). Pure, so tests can run it.
 */

/**
 * How late, in frames, the copy is looked for after where the clocks put the backing: 200 ms at 48 kHz. The speaker's
 * own delay is not all told: Serj's phone, 36 ms (4.61)...
 */
private const val LATEST = 9_600

/** ...and how early: 50 ms, for a phone whose clocks tell of more delay than its speaker has (Serj, 4.63). */
private const val EARLIEST = 2_400

/** A part of the take's own copy is looked for this near (10 ms) to the whole take's, else it keeps the take's... */
private const val NEAR = 480

/** ...as it does when found within this many frames of that edge. */
private const val EDGE = 48

/**
 * How far apart, in frames (2 ms), the two halves of the take may find the copy: the speaker's comes at one lag all
 * through, while a part played along with the song wanders and must not be taken for it.
 */
private const val STEADY = 96

/** How many frames of the backing make one sample of the copy: 1 ms at 48 kHz, the speaker's own ring... */
private const val BLEED_TAPS = 48

/**
 * ...of which these lie past its strongest moment, in backing not yet heard, room for the clocks to be a little off;
 * the rest reach back into what was played before, still ringing.
 */
private const val TAPS_BEFORE = 8

/** Frames of backing kept at either end of a stretch of voice, room for any lag and tap. */
internal const val BLEED_MARGIN = LATEST + BLEED_TAPS

/** Below this likeness of the voice and the backing, both made flat ([WHITENING]), no copy to speak of: headphones. */
private const val MIN_LIKENESS = 0.1

/**
 * The lag is looked for with the voice and the backing made flat, each sample less what the backing's last this many
 * foretell: a song's held chords repeat, alike at many lags; their changes stand out at one. Plain likeness picked a
 * wrong lag on Serj's strummed chords, flat found the right one in 4 stretches.
 */
private const val WHITENING = 16

/** How many lags one core looks at in a go: the whole search, the costliest step of a save, spread over all. */
private const val LAG_SLICE = 512

/** Keeps the working out steady where the backing has little in some pitches. */
private const val RIDGE = 1e-3

/**
 * The speaker's copy in one channel of the voice: [taps] frames of the backing from [start] frames on (against the
 * voice's frame, where the clocks put the backing), added up.
 */
internal class Bleed(val start: Int, private val taps: FloatArray) {
    /** Just past the backing the copy reaches. */
    val end get() = start + taps.size

    /** The copy under frame [f] of a stretch of voice whose backing, from its frame [from] on, is [reference]. */
    fun at(reference: FloatArray, f: Int, from: Int): Float {
        val base = f + start - from
        var sum = 0f
        for (t in taps.indices) sum += taps[t] * reference[base + t]
        return sum
    }
}

/** A stretch of one channel of the voice, -1..1, and the backing under it, [BLEED_MARGIN] longer each end. */
internal class Stretch(val voice: FloatArray, val reference: FloatArray)

/**
 * The speaker's copy in a channel of the voice, from [stretches] of it, heard [lag] frames after where the clocks put
 * the backing ([echoLag]): how the backing around there adds up to the voice, by least squares.
 */
internal fun fitBleed(stretches: List<Stretch>, lag: Int): Bleed {
    val start = lag + TAPS_BEFORE - BLEED_TAPS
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
    return Bleed(start, solve(BLEED_TAPS, ridged(auto), cross))
}

/** Least squares' equations from a sound's likeness to itself at each lag [auto], kept steady ([RIDGE]). */
private fun ridged(auto: DoubleArray) = { i: Int, j: Int -> auto[abs(i - j)] * (if (i == j) 1 + RIDGE else 1.0) }

/**
 * How late, in frames, the speaker's copy came in [stretches] of the voice (negative: after where the clocks put the
 * backing), where the voice is most like the backing, both made flat ([WHITENING]). Null when hardly like it at all
 * (headphones) or found elsewhere by either half of the take ([STEADY]). Given [around], a lag already found, only
 * near it ([NEAR]): a run has too little sound to look all over; null when not there.
 */
internal fun echoLag(stretches: List<Stretch>, around: Int? = null): Int? {
    val flat = flattening(stretches)
    val voices = stretches.map { flat(it.voice) }
    val references = stretches.map { flat(it.reference) }
    val find = { from: Int, to: Int, among: List<Int> ->
        val (low, high) = from.coerceAtLeast(-LATEST) to to.coerceAtMost(EARLIEST)
        likest(among.map { voices[it] }, among.map { references[it] }, low, high)
    }
    val all = stretches.indices.toList()
    if (around != null) return find(around - NEAR, around + NEAR, all)?.takeIf { abs(it - around) < NEAR - EDGE }
    val lag = find(-LATEST, EARLIEST, all) ?: return null
    if (all.size < 2) return lag
    val halves = all.partition { it % 2 == 0 }.toList()
    // A half too quiet to tell (held chords, no strum in it) has no say.
    val steady = halves.all { half -> find(lag - NEAR, lag + NEAR, half)?.let { abs(it - lag) <= STEADY } != false }
    return lag.takeIf { steady }
}

/**
 * The lag from [from] to [to] at which [voices] are most like their [references]; null when hardly like at all. The
 * lags are looked at [LAG_SLICE] at a time on all cores, each added up as ever, so the answer is the same.
 */
private fun likest(voices: List<FloatArray>, references: List<FloatArray>, from: Int, to: Int): Int? {
    val pairs = voices.zip(references)
    val likeness = (0..to - from step LAG_SLICE).toList().onCores { start ->
        val slice = DoubleArray(minOf(LAG_SLICE, to - from + 1 - start))
        for ((voice, reference) in pairs) {
            for (n in voice.indices) {
                val v = voice[n]
                val first = n + BLEED_MARGIN + from + start
                for (k in slice.indices) slice[k] += v * reference[first + k]
            }
        }
        slice
    }.reduce(DoubleArray::plus)
    var voicePower = 0.0
    var backingPower = 0.0
    for ((voice, reference) in pairs) {
        for (n in voice.indices) {
            val r = reference[n + BLEED_MARGIN]
            voicePower += voice[n] * voice[n]
            backingPower += r * r
        }
    }
    val best = likeness.indices.maxBy { abs(likeness[it]) }
    // Not a number over a song silent all through: nothing to flatten, no copy.
    if (!(abs(likeness[best]) >= MIN_LIKENESS * sqrt(voicePower * backingPower)) || voicePower == 0.0) return null
    return best + from
}

/** What makes a sound flat ([WHITENING]): each sample less what the backing's last ones foretell, by least squares. */
private fun flattening(stretches: List<Stretch>): (FloatArray) -> FloatArray {
    val auto = DoubleArray(WHITENING + 1)
    for (s in stretches) {
        val r = s.reference
        for (k in auto.indices) for (n in k until r.size) auto[k] += r[n].toDouble() * r[n - k]
    }
    val a = solve(WHITENING, ridged(auto), auto.copyOfRange(1, WHITENING + 1))
    return { x ->
        FloatArray(x.size) { n ->
            var y = x[n]
            for (k in 1..minOf(WHITENING, n)) y -= a[k - 1] * x[n - k]
            y
        }
    }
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
