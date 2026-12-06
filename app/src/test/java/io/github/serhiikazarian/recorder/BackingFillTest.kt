package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.splashAt
import io.github.serhiikazarian.recorder.ui.swell
import io.github.serhiikazarian.recorder.ui.waveRoom
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The waves and splashes of the orange rising in an overdub's mic disc (2.67). */
class BackingFillTest {
    @Test
    fun itStartsAndEndsFlat() {
        assertEquals(0f, waveRoom(0f), 0f)
        assertEquals(0f, waveRoom(1f), 0f)
        assertEquals(1f, waveRoom(0.5f), 0f)
    }

    @Test
    fun theSurfaceStaysWithinItsWaveHeight() {
        val heights = (0..1_000 step 7).flatMap { ms -> (0..20).map { swell(it / 20f, ms * 37L, behind = false) } }
        assertTrue(heights.all { abs(it) <= 1f })
    }

    @Test
    fun theSurfaceMovesFromFrameToFrameGently() {
        val step = (0..20).maxOf { abs(swell(it / 20f, 1_016, false) - swell(it / 20f, 1_000, false)) }
        assertTrue(step > 0f && step < 0.1f)
    }

    @Test
    fun splashesComeNowAndThenNotAlwaysAndLeapFromWithinTheDisc() {
        val frames = (0L until 60_000L step 16).map { splashAt(it) }
        val inAir = frames.count { it != null }.toFloat() / frames.size
        assertTrue(inAir > 0.05f && inAir < 0.5f)
        assertTrue(frames.filterNotNull().all { (across, hop) -> across in 0.3f..0.7f && hop in 0f..1f })
    }

    @Test
    fun aSplashIsTheSameEveryTimeItIsAsked() = assertEquals(splashAt(12_345), splashAt(12_345))
}
