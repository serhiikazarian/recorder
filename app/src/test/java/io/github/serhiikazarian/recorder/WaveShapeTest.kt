package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live waveform's shape: hills, no lone bars, colour only where loud sound holds. */
class WaveShapeTest {
    private val quiet = FloatArray(20) { 0.1f }

    /** Loud sound held for [bars] levels (60 ms each), with quiet before and after. */
    private fun held(bars: Int) = waveShape(quiet + FloatArray(bars) { 1f } + quiet)

    /**
     * Serj talking close to the phone, read off his 1.94 screenshot: the phone pins nearly every level at the
     * ceiling, with a few shallow dips.
     */
    private val phoneTalk = floatArrayOf(
        0.973f, 0.999f, 1f, 1f, 1f, 1f, 1f, 0.761f, 1f, 1f, 1f, 1f, 0.986f, 0.917f, 0.968f, 0.973f, 0.972f, 1f, 1f,
        1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.977f, 0.955f, 1f, 0.993f, 1f, 0.98f, 0.93f, 0.992f,
    )

    @Test
    fun silenceIsFlat() {
        assertEquals(0f, waveShape(FloatArray(30)).max(), 0f)
        assertEquals(0, waveShape(FloatArray(0)).size)
    }

    @Test
    fun aLoneLoudBarBecomesASmallHill() {
        val shape = waveShape(FloatArray(41) { if (it == 20) 1f else 0.2f })
        assertTrue(shape[20] < 0.35f)
        for (away in 1..5) {
            assertTrue(shape[20 - away] < shape[21 - away])
            assertTrue(shape[20 + away] < shape[19 + away])
        }
    }

    @Test
    fun aQuieterBarAmongLoudOnesIsADipNotAHole() {
        val shape = waveShape(quiet + FloatArray(12) { 1f } + floatArrayOf(0.9f) + FloatArray(12) { 1f } + quiet)
        val dip = quiet.size + 12
        assertTrue(shape[dip] < shape[dip - 1] && shape[dip] < shape[dip + 1])
        assertTrue(shape[dip] > 0.7f * shape[dip - 1])
    }

    @Test
    fun aLoudStretchGrowsTallerTheLongerItHolds() {
        val heights = listOf(2, 4, 8, 12, 20, 35, 60).map { held(it).max() }
        assertEquals(heights.sorted(), heights)
        assertTrue(heights.first() < 0.4f)
        assertTrue(heights.last() > 0.97f)
    }

    @Test
    fun ordinaryCloseTalkStaysAlmostWhite() {
        val hottest = heat(waveShape(quiet + phoneTalk + quiet).max())
        assertTrue(hottest < 2f) // yellow tips at most, never an orange top
        assertEquals(0f, heat(held(12).max()), 0f) // 0.7 s without a pause: plain
    }

    @Test
    fun onlyLoudSoundThatHoldsTurnsRed() {
        assertEquals(FULL_HEAT, heat(held(60).max()), 0.2f)
        val natural = FloatArray(60) { floatArrayOf(0.75f, 0.7f, 0.78f, 0.6f, 0.72f, 0.79f, 0.5f, 0.3f)[it % 8] }
        assertEquals(0f, heat(waveShape(natural).max()), 0f)
    }

    @Test
    fun aBarIsHottestAtItsTipsAndOneStepCoolerAtItsHeart() {
        assertEquals(1f, heatAt(1f, 1f), 0f) // yellow tips
        assertEquals(0f, heatAt(1f, 0f), 0f) // over a plain heart
        assertEquals(1f, heatAt(2f, 0f), 0f) // orange tops over a yellow heart
        assertEquals(3f, heatAt(FULL_HEAT, 0f), 0f) // red all through
        assertTrue(heatAt(1f, 0.5f) < 0.25f) // the colour keeps to the tips
    }
}
