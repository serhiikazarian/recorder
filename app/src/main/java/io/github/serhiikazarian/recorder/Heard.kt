package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Loudness as the ear hears it, by the broadcasters' measure (ITU-R BS.1770, K-weighting): the highs from some 2 kHz
 * up count 4 dB more, the lowest less. Plain power took a bright voice for quieter than it sounds and a warm guitar for
 * louder (Serj, 4.59: "acoustic guitar, it is too quiet. Voice on the other hand is too loud"). Pure, so tests run it.
 */

/** The ear's lift of the highs: a shelf this many dB up... */
private const val SHELF_DB = 3.99984385397

/** ...from about here, in Hz... */
private const val SHELF_HZ = 1681.9744509555319

/** ...this steep. */
private const val SHELF_Q = 0.7071752369554193

/** And what it hardly hears: the lows cut under here, in Hz... */
private const val LOW_CUT_HZ = 38.13547087613982

/** ...this steep. */
private const val LOW_CUT_Q = 0.5003270373253953

/**
 * Where a part is weighed against its backing: octave bands, centred here (Hz), from a guitar's low strings to a
 * voice's sibilance. A song covers some pitches and leaves others open; what is played there is heard over it.
 */
private val BAND_HZ = doubleArrayOf(125.0, 250.0, 500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0)

/** Each band's steepness: an octave wide. */
private const val BAND_Q = 1.4142135623730951

/**
 * Sound as heard: its mean [power], and the share of it in each octave band ([BAND_HZ]), both K-weighted; and its
 * loudest sample, as it is, [peak].
 */
internal class Heard(val power: Double, val bands: DoubleArray, val peak: Float)

/** [samples], [channels] interleaved at [rate] a second, as heard ([Heard]): each channel's, averaged. */
internal fun heard(samples: FloatArray, channels: Int, rate: Int): Heard {
    var power = 0.0
    var peak = 0f
    val bands = DoubleArray(BAND_HZ.size)
    for (c in 0 until channels) {
        val shelf = shelf(rate)
        val cut = lowCut(rate)
        val passes = BAND_HZ.map { bandPass(rate, it) }
        var i = c
        while (i < samples.size) {
            peak = maxOf(peak, abs(samples[i]))
            val y = cut.next(shelf.next(samples[i].toDouble()))
            power += y * y
            for (b in bands.indices) bands[b] += passes[b].next(y).let { it * it }
            i += channels
        }
    }
    val count = samples.size.coerceAtLeast(1).toDouble()
    return Heard(power / count, DoubleArray(bands.size) { bands[it] / count }, peak)
}

/** A two-pole filter, from its coefficients over a0, with its memory of the last two samples in and out. */
private class Biquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun next(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }
}

private fun shelf(rate: Int): Biquad {
    val a = 10.0.pow(SHELF_DB / 40)
    val w = 2 * PI * SHELF_HZ / rate
    val c = cos(w)
    val s = 2 * sqrt(a) * sin(w) / (2 * SHELF_Q)
    val a0 = (a + 1) - (a - 1) * c + s
    return Biquad(
        a * ((a + 1) + (a - 1) * c + s) / a0,
        -2 * a * ((a - 1) + (a + 1) * c) / a0,
        a * ((a + 1) + (a - 1) * c - s) / a0,
        2 * ((a - 1) - (a + 1) * c) / a0,
        ((a + 1) - (a - 1) * c - s) / a0,
    )
}

private fun lowCut(rate: Int): Biquad {
    val w = 2 * PI * LOW_CUT_HZ / rate
    val c = cos(w)
    val alpha = sin(w) / (2 * LOW_CUT_Q)
    val a0 = 1 + alpha
    return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
}

/** An octave around [hz], its middle passed whole. */
private fun bandPass(rate: Int, hz: Double): Biquad {
    val w = 2 * PI * hz / rate
    val alpha = sin(w) / (2 * BAND_Q)
    val a0 = 1 + alpha
    return Biquad(alpha / a0, 0.0, -alpha / a0, -2 * cos(w) / a0, (1 - alpha) / a0)
}
