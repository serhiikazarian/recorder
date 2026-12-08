package io.github.serhiikazarian.recorder

import kotlin.math.PI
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

/** The mean power, as heard, of [samples], [channels] interleaved at [rate] a second: each channel's, averaged. */
internal fun heardPower(samples: FloatArray, channels: Int, rate: Int): Double {
    if (samples.isEmpty()) return 0.0
    var power = 0.0
    for (c in 0 until channels) {
        val shelf = shelf(rate)
        val cut = lowCut(rate)
        var i = c
        while (i < samples.size) {
            val y = cut.next(shelf.next(samples[i].toDouble()))
            power += y * y
            i += channels
        }
    }
    return power / samples.size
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
