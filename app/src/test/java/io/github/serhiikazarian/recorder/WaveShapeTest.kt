package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live waveform's shape: heights as plain as the level, colour only where loud sound holds. */
class WaveShapeTest {
    private val quiet = FloatArray(20) { 0.1f }

    /** How hot it gets when loud sound holds for [bars] levels (60 ms each), with quiet before and after. */
    private fun held(bars: Int) = waveShape(quiet + FloatArray(bars) { 1f } + quiet).heats

    /**
     * Serj talking close to the phone, read off his 1.94 screenshot: the phone pins nearly every level at the
     * ceiling, with a few shallow dips.
     */
    private val phoneTalk = floatArrayOf(
        0.973f, 0.999f, 1f, 1f, 1f, 1f, 1f, 0.761f, 1f, 1f, 1f, 1f, 0.986f, 0.917f, 0.968f, 0.973f, 0.972f, 1f, 1f,
        1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.977f, 0.955f, 1f, 0.993f, 1f, 0.98f, 0.93f, 0.992f,
    )

    @Test
    fun silenceIsFlatAndPlain() {
        val shape = waveShape(FloatArray(30))
        assertEquals(0f, shape.heights.max(), 0f)
        assertEquals(0f, shape.heats.max(), 0f)
        assertEquals(0, waveShape(FloatArray(0)).heights.size)
    }

    @Test
    fun heightsAreThePlainLevelFromDotsToTallBars() {
        assertEquals(1f, waveShape(FloatArray(30) { 1f }).heights[15], 0.001f)
        assertEquals(0.09f, waveShape(FloatArray(30) { 0.3f }).heights[15], 0.005f)
        // A lone loud bar stays tall, as it used to; its neighbours get only a hint of it.
        val lone = waveShape(FloatArray(41) { if (it == 20) 1f else 0.2f }).heights
        assertTrue(lone[20] > 0.75f)
        assertTrue(lone[19] < 0.2f && lone[21] < 0.2f)
    }

    @Test
    fun ordinaryCloseTalkStaysAlmostWhite() {
        assertTrue(waveShape(quiet + phoneTalk + quiet).heats.max() < 2f) // yellow tips at most, never an orange top
        assertEquals(0f, held(12).max(), 0f) // 0.7 s without a pause: plain
        assertEquals(0f, waveShape(FloatArray(41) { if (it == 20) 1f else 0.2f }).heats.max(), 0f)
    }

    @Test
    fun colourClimbsOnlyWhileLoudSoundHolds() {
        val hottest = listOf(12, 20, 30, 35, 45, 60).map { held(it).max() }
        assertEquals(hottest.sorted(), hottest)
        assertTrue(hottest[2] > 1f && hottest[2] < 2.5f) // 1.8 s: yellow going orange
        assertEquals(FULL_HEAT, hottest.last(), 0f) // 3.6 s: red all through
        val natural = FloatArray(60) { floatArrayOf(0.75f, 0.7f, 0.78f, 0.6f, 0.72f, 0.79f, 0.5f, 0.3f)[it % 8] }
        assertEquals(0f, waveShape(natural).heats.max(), 0f)
    }

    @Test
    fun theHottestBarStandsAmongCoolerAndCoolerOnes() {
        val heats = held(35)
        val peak = heats.indices.maxByOrNull { heats[it] }!!
        for (i in 0 until heats.size - 1) {
            assertTrue(if (i < peak) heats[i] <= heats[i + 1] else heats[i] >= heats[i + 1])
        }
    }

    @Test
    fun aQuieterBarBetweenHotOnesIsNeverLeftPlain() {
        val at = quiet.size + 30
        for (dip in listOf(0.95f, 0.9f, 0.8f, 0.5f)) {
            val heats = waveShape(quiet + FloatArray(30) { 1f } + dip + FloatArray(30) { 1f } + quiet).heats
            assertTrue(heats[at] > 0.5f)
            // No bar is more than one colour step cooler than the cooler of its two neighbours.
            for (i in 1 until heats.size - 1) {
                assertTrue(heats[i] >= minOf(heats[i - 1], heats[i + 1]) - 1f)
            }
            // Between red bars, a bar a little quieter is still orange at least.
            if (dip == 0.9f) assertTrue(heats[at] > 2f)
        }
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
