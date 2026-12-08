package io.github.serhiikazarian.recorder

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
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
    fun aLevelReadSlowerGlidesInFromTheLastOne() {
        val next = appendLegato(floatArrayOf(0.2f), 0.6f, steps = 4, max = 240)
        assertEquals(5, next.size)
        assertEquals(0.6f, next.last(), 1e-6f)
        // Rising all the way, gently at both ends.
        assertTrue(next.toList().zipWithNext().all { (a, b) -> b > a })
        assertTrue(next[1] - next[0] < next[2] - next[1])
    }

    @Test
    fun theFirstLevelReadSlowerIsHeldFlat() {
        assertArrayEquals(FloatArray(4) { 0.5f }, appendLegato(FloatArray(0), 0.5f, steps = 4, max = 240), 0f)
    }

    @Test
    fun theCrescendoRisesFromTheOldestIntoTheNewest() {
        val shaped = crescendo(FloatArray(60) { 1f }, bars = 40, floor = 0.15f)
        assertEquals(0.15f, shaped.first(), 1e-6f)
        assertEquals(1f, shaped.last(), 1e-6f)
        assertTrue(shaped.toList().zipWithNext().all { (a, b) -> b >= a })
    }
}
