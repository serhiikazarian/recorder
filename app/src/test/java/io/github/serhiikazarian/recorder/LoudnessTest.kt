package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    private val rate = 48_000

    /** How much louder a tone at [hz] is heard than its plain power, in dB. */
    private fun liftDb(hz: Double): Double {
        val tone = FloatArray(rate) { sin(2 * PI * hz * it / rate).toFloat() }
        return 10 * log10(heardPower(tone, 1, rate) / 0.5)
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
        assertEquals(heardPower(mono, 1, rate) / 2, heardPower(stereo, 2, rate), 1e-6)
    }
}
