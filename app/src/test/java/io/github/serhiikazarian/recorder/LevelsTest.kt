package io.github.serhiikazarian.recorder

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/** The waveform history the recording service keeps for the screen. */
class LevelsTest {
    @Test
    fun startsFromEmpty() {
        assertArrayEquals(floatArrayOf(0.5f), appendLevel(FloatArray(0), 0.5f, 240), 0f)
    }

    @Test
    fun keepsOldestFirstAndAddsAtTheEnd() {
        val next = appendLevel(floatArrayOf(0.1f, 0.2f), 0.3f, 240)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), next, 0f)
    }

    @Test
    fun neverGrowsPastTheLimit() {
        var levels = FloatArray(0)
        repeat(10_000) { levels = appendLevel(levels, it / 10_000f, 240) }
        assertEquals(240, levels.size)
        // The newest value is last and the oldest kept is exactly 239 samples before it.
        assertEquals(9_999 / 10_000f, levels.last(), 0f)
        assertEquals(9_760 / 10_000f, levels.first(), 0f)
    }

    @Test
    fun alwaysReturnsANewArrayAndLeavesTheOldOneAlone() {
        val old = floatArrayOf(0.1f, 0.2f)
        val next = appendLevel(old, 0.3f, 2)
        assertNotSame(old, next)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f), old, 0f)
        assertArrayEquals(floatArrayOf(0.2f, 0.3f), next, 0f)
    }

    @Test
    fun aLevelWarmsToYellowThenReddensUpToTheCeiling() {
        assertEquals(0f, heat(0f), 0f)
        assertEquals(0f, heat(levelFromAmplitude(8_000)), 0f) // about -12 dBFS: plain
        assertEquals(1f, heat(levelFromAmplitude(16_422)), 0.01f) // -6 dBFS: yellow
        assertEquals(1.5f, heat(levelFromAmplitude(22_700)), 0.05f) // about -3 dBFS: orange
        assertEquals(2f, heat(levelFromAmplitude(31_500)), 0f) // the ceiling: red
        assertEquals(2f, heat(levelFromAmplitude(32_767)), 0f)
    }

    @Test
    fun heatNeverStepsBackAsTheLevelRises() {
        var last = 0f
        for (amplitude in 0..32_767 step 50) {
            val now = heat(levelFromAmplitude(amplitude))
            assertEquals(true, now >= last)
            last = now
        }
    }
}
