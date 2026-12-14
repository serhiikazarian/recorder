package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.LiveGlide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One frame of a 120 Hz screen, near enough. */
private const val FRAME_MS = 8L

/** How often the recording service means to add a level. */
private const val STEP_MS = 60f

/** The live waveform strip on the frame clock ([LiveGlide]). */
class LiveGlideTest {
    /**
     * Where the strip is drawn, in bars from its start, at each frame over [frames], levels coming in at [arrivals]:
     * each level moves the resting strip one bar left, the glide draws it [LiveGlide.behind] bars back to the right.
     */
    private fun drawn(arrivals: List<Long>, frames: Long): List<Float> {
        val glide = LiveGlide(STEP_MS)
        var next = 0
        var levels = 0
        return (0 until frames).map { it * FRAME_MS }.map { frame ->
            while (next < arrivals.size && arrivals[next] <= frame) {
                glide.arrive(arrivals[next++])
                levels++
            }
            glide.at(frame) - levels
        }
    }

    /**
     * Serj on 5.05: "It's okay now but it's a bit jittery". Levels come in later than meant and unevenly, here 64 ms
     * apart give or take 12: the strip still moves every frame, never back, and its pace stays within a tenth.
     */
    @Test
    fun unevenLevelsNeverShow() {
        val arrivals = (0 until 200).map { it * 64L + (it % 3 - 1) * 12 }
        val paces = drawn(arrivals, frames = 1_500).drop(300).zipWithNext { a, b -> (a - b) * STEP_MS / FRAME_MS }
        assertTrue("stops or goes back: ${paces.min()}", paces.min() > 0f)
        assertTrue("uneven: ${paces.min()}..${paces.max()}", paces.max() / paces.min() < 1.2f)
    }

    /** A pause stops the strip where it is; the first level after it starts it again from there, without a jump. */
    @Test
    fun aPauseNeverJumps() {
        val arrivals = (0 until 20).map { it * 60L } + (0 until 20).map { 3_000L + it * 60 }
        val steps = drawn(arrivals, frames = 500).zipWithNext { a, b -> a - b }
        assertTrue("jumps: ${steps.max()}", steps.max() < 0.3f)
        assertTrue("goes back: ${steps.min()}", steps.min() >= 0f)
    }

    /** After a long stall, levels that pile up are not glided through one by one: the strip jumps to the present. */
    @Test
    fun aStallCatchesUp() {
        val glide = LiveGlide(STEP_MS)
        repeat(10) { glide.arrive(1_000L) }
        assertTrue(glide.behind <= 4f)
        glide.at(0)
        assertEquals(0f, glide.at(1_000), 0f)
    }
}
