package io.github.serhiikazarian.recorder

import kotlin.math.abs
import kotlin.math.ln

/*
 * Whether an overdub's part is a voice, by how its pitch moves: a voice never holds a note quite still and slides
 * between notes, a fretted string holds its pitch to a hair and steps. Serj's takes (4.64): his voice moved 8.3 cents
 * from one 10 ms to the next and slid 53% of the time; his guitar melody 0.4 cents and 0.7%, the chords under it 1.7
 * and 0%. Pitch by YIN (de Cheveigné and Kawahara, 2002). Pure, so tests run it.
 */

/** Pitch is followed at about this rate (Hz): enough for a voice's highest notes, a third of the work. */
private const val PITCH_RATE = 16_000

/** Each pitch is read over 40 ms... */
private const val FRAME_S = 0.04

/** ...every 10 ms. */
private const val HOP_S = 0.01

/** Pitches looked for, Hz: a low male voice to a high female one. */
private const val LOWEST_HZ = 70.0
private const val HIGHEST_HZ = 1_000.0

/** How clearly a moment must repeat to have a pitch at all (YIN's threshold): chords and noise have none. */
private const val CLEAR = 0.15

/** Moments within this much power of the part's loud ones (20 dB) count; quieter ones are its pauses. */
private const val HEARD = 1e-2

/** A move of pitch larger than this, in cents, from one 10 ms to the next is a new note, not a wobble. */
private const val NEW_NOTE_CENTS = 80.0

/** A voice: its pitch wobbles at least this much (cents, median, 10 ms apart)... */
private const val WOBBLE_CENTS = 4.0

/** ...and slides 20 to 150 cents over 30 ms in at least this share of its moments. */
private const val SLIDING = 0.15
private const val SLIDE_CENTS = 20.0
private const val SLIDE_MOST_CENTS = 150.0

/**
 * Whether [stretches] of a part, mono at [rate] a second, sound sung: their pitch wobbles and slides ([WOBBLE_CENTS],
 * [SLIDING]).
 */
internal fun sung(stretches: List<FloatArray>, rate: Int): Boolean {
    val cents = stretches.flatMap { pitches(it, rate).toList() + List(3) { Double.NaN } }
    val wobbles = ArrayList<Double>()
    var slides = 0
    var steady = 0
    for (i in 1 until cents.size) {
        val step = abs(cents[i] - cents[i - 1])
        if (step < NEW_NOTE_CENTS) wobbles += step
        if (i < 3 || cents.slice(i - 3..i).any { it.isNaN() }) continue
        val slide = abs(cents[i] - cents[i - 3])
        if (slide > SLIDE_CENTS && slide < SLIDE_MOST_CENTS) slides++
        steady++
    }
    if (wobbles.isEmpty() || steady == 0) return false
    return wobbles.sorted()[wobbles.size / 2] >= WOBBLE_CENTS && slides >= SLIDING * steady
}

/** The pitch of [part] every [HOP_S], in cents above 1 Hz; NaN where it has none or is quiet. */
internal fun pitches(part: FloatArray, rate: Int): DoubleArray {
    val step = (rate / PITCH_RATE).coerceAtLeast(1)
    val x = FloatArray(part.size / step) { i ->
        var sum = 0f
        for (j in 0 until step) sum += part[i * step + j]
        sum / step
    }
    val r = rate.toDouble() / step
    val frame = (FRAME_S * r).toInt()
    val hop = (HOP_S * r).toInt()
    val shortest = (r / HIGHEST_HZ).toInt()
    val longest = (r / LOWEST_HZ).toInt()
    val count = ((x.size - frame - longest - 2) / hop + 1).coerceAtLeast(0)
    val powers = DoubleArray(count) { k -> (0 until frame).sumOf { x[k * hop + it].toDouble() * x[k * hop + it] } }
    val loud = powers.sortedArray().getOrElse((count - 1) * 9 / 10) { 0.0 } * HEARD
    // Each moment on its own, so on all cores.
    return (0 until count).toList().onCores { k ->
        val period = if (powers[k] > loud) period(x, k * hop, frame, shortest, longest) else Double.NaN
        CENTS_PER_E * ln(r / period)
    }.toDoubleArray()
}

/** 1200 cents an octave, as a natural log. */
private val CENTS_PER_E = 1_200 / ln(2.0)

/** The period, in samples, at which [x] from [at] on repeats over [frame] (YIN); NaN if it hardly repeats. */
private fun period(x: FloatArray, at: Int, frame: Int, shortest: Int, longest: Int): Double {
    val d = DoubleArray(longest + 2)
    for (t in 1..longest + 1) {
        var sum = 0.0
        for (i in 0 until frame) {
            val diff = (x[at + i] - x[at + i + t]).toDouble()
            sum += diff * diff
        }
        d[t] = sum
    }
    var total = 0.0
    val norm = DoubleArray(longest + 2) { 1.0 }
    for (t in 1..longest + 1) {
        total += d[t]
        norm[t] = if (total > 0) d[t] * t / total else 1.0
    }
    for (t in shortest until longest) {
        if (norm[t] < CLEAR && norm[t] <= norm[t + 1]) {
            val bend = norm[t - 1] - 2 * norm[t] + norm[t + 1]
            return if (bend > 0) t + (norm[t - 1] - norm[t + 1]) / (2 * bend) else t.toDouble()
        }
    }
    return Double.NaN
}
