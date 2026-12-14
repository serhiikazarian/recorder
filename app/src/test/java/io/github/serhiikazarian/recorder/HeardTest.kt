package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeardTest {
    private val rate = 48_000

    /** How much louder a tone at [hz] is heard than its plain power, in dB. */
    private fun liftDb(hz: Double): Double {
        val tone = FloatArray(rate) { sin(2 * PI * hz * it / rate).toFloat() }
        return 10 * log10(heard(tone, 1, rate).power / 0.5)
    }

    @Test
    fun theHighsCountMoreAndTheLowsLess() {
        assertEquals(3.4, liftDb(4_000.0) - liftDb(1_000.0), 0.2)
        assertEquals(-1.6, liftDb(100.0) - liftDb(1_000.0), 0.2)
    }

    @Test
    fun aBrightVoiceIsHeardLouderThanAWarmGuitarOfTheSamePower() {
        assertTrue(liftDb(2_500.0) > liftDb(200.0) + 2)
    }

    @Test
    fun channelsAreAveraged() {
        val mono = FloatArray(rate) { sin(2 * PI * 1_000.0 * it / rate).toFloat() }
        val stereo = FloatArray(2 * rate) { if (it % 2 == 0) mono[it / 2] else 0f }
        assertEquals(heard(mono, 1, rate).power / 2, heard(stereo, 2, rate).power, 1e-6)
        // Its loudest sample as it is, on any channel.
        assertEquals(0.7f, heard(floatArrayOf(0.2f, -0.7f, 0.5f, 0f), 2, rate).peak, 0f)
    }

    @Test
    fun aToneSoundsInItsOwnOctave() {
        val tone = FloatArray(rate) { sin(2 * PI * 1_000.0 * it / rate).toFloat() }
        val heard = heard(tone, 1, rate)
        assertEquals(3, heard.bands.indices.maxBy { heard.bands[it] })
        assertEquals(heard.power, heard.bands[3], heard.power * 0.05)
        assertTrue(heard.bands[1] < heard.bands[3] / 20)
    }
}
