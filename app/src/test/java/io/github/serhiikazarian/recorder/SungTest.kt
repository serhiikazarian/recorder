package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A voice told from a guitar by how its pitch moves (Sung.kt). */
class SungTest {
    private val rate = 48_000

    /** [seconds] of a tone with a few harmonics whose pitch at each moment, in Hz, is [hz], [loud] as it goes. */
    private fun tone(seconds: Double, hz: (Double) -> Double, loud: (Double) -> Double): FloatArray {
        var phase = 0.0
        return FloatArray((seconds * rate).toInt()) { n ->
            val t = n.toDouble() / rate
            phase += 2 * PI * hz(t) / rate
            ((1..5).sumOf { sin(it * phase) / it } * 0.3 * loud(t)).toFloat()
        }
    }

    private val notes = listOf(220.0, 247.0, 262.0, 294.0)

    @Test
    fun aVoiceThatWobblesAndSlidesIsSung() {
        // Each note half a second, slid into over 80 ms, with a 5.5 Hz vibrato of 40 cents.
        val voice = tone(3.0, { t ->
            val i = (t / 0.5).toInt()
            val into = ((t % 0.5) / 0.08).coerceAtMost(1.0)
            val from = notes[(i + 3) % 4]
            val to = notes[i % 4]
            (from + (to - from) * into) * 2.0.pow(40.0 / 1200 * sin(2 * PI * 5.5 * t))
        }, { 1.0 })
        assertTrue(sung(listOf(voice), rate))
    }

    @Test
    fun aPluckedMelodyIsNot() {
        // Each note held still a third of a second, struck and fading.
        val guitar = tone(3.0, { t -> notes[(t * 3).toInt() % 4] }, { t -> exp(-(t % (1.0 / 3)) * 8) })
        assertFalse(sung(listOf(guitar), rate))
    }

    @Test
    fun silenceIsNot() {
        assertFalse(sung(listOf(FloatArray(rate)), rate))
        assertFalse(sung(emptyList(), rate))
    }
}
