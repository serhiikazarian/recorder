package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.SeekGlide
import io.github.serhiikazarian.recorder.ui.glideWaitMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One frame of a 120 Hz screen, near enough. */
private const val FRAME_MS = 8L

/** The seek bar's thumb on its own clock ([SeekGlide]), which Trim's dot runs on too. */
class GlideTest {
    /** The thumb's pace from each frame to the next, as a share of the playback [speed]: 1 is dead even. */
    private fun paces(drawn: List<Float>, speed: Float) = drawn.zipWithNext { a, b -> (b - a) / (FRAME_MS * speed) }

    /**
     * Serj on 2.16: "If play speed is anything other than 1x - it behaves weirdly, jumps back sometimes after
     * being paused and resumed jitters". The readings here are worse than a phone's: 20 a second, each up to
     * 60 ms off, and 400 ms behind for the first 300 ms, as after a start. The thumb's pace stays within a tenth.
     */
    @Test
    fun unevenReadingsNeverShowAtAnySpeed() {
        for (speed in listOf(1f, 1.3f, 1.5f, 2f)) {
            val glide = SeekGlide(start = 0f)
            val drawn = (0L until 600).map { it * FRAME_MS }.map { frame ->
                val read = frame / 50
                val misread = (read % 3 - 1) * 60 - if (frame < 300) 400 else 0
                val reported = (read * 50 * speed + misread).coerceAtLeast(0f)
                glide.at(frame, reported, end = 60_000f, speed = speed)
            }
            assertTrue("at $speed×", paces(drawn, speed).all { it in 0.89f..1.11f })
            assertEquals(599 * FRAME_MS * speed, drawn.last(), 30f)
        }
    }

    /** After a pause the thumb goes on from where it stopped, not from the player's reading, and closes on it. */
    @Test
    fun aResumeGoesOnFromTheThumbsOwnPlace() {
        val glide = SeekGlide(start = 5_300f)
        val drawn = (0L until 700).map { it * FRAME_MS }.map { frame ->
            glide.at(frame, reported = 5_000f + frame * 2f, end = 60_000f, speed = 2f)
        }
        assertEquals(5_300f, drawn.first(), 0f)
        assertTrue(paces(drawn, speed = 2f).all { it in 0.89f..1.01f })
        assertEquals(5_000f + 699 * FRAME_MS * 2f, drawn.last(), 20f)
    }

    /** The thumb turns at the end by its own clock; the player turning a little later does not pull it back. */
    @Test
    fun aLoopedRecordingsThumbTurnsByItself() {
        val glide = SeekGlide(start = 0f)
        val steps = (0L until 600).map { it * FRAME_MS }.map { frame ->
            glide.at(frame, reported = (frame * 2f - 80f).mod(3_000f), end = 3_000f, speed = 2f, loops = true)
        }.zipWithNext { a, b -> b - a }
        val turns = steps.filter { it < 0 }
        assertEquals(3, turns.size)
        assertTrue("$turns", turns.all { it < -2_900f })
        assertTrue(steps.filter { it >= 0 }.all { it in 14f..18f })
    }

    /** In Trim the loop is the kept part: the dot turns at the end handle back to the start handle, never before it. */
    @Test
    fun aLoopedTrimTurnsBetweenTheHandles() {
        val glide = SeekGlide(start = 1_000f)
        val drawn = (0L until 600).map { it * FRAME_MS }.map { frame ->
            val reported = 1_000f + (frame - 40f).coerceAtLeast(0f).mod(2_000f)
            glide.at(frame, reported, end = 3_000f, speed = 1f, loops = true, from = 1_000f)
        }
        assertTrue(drawn.all { it in 1_000f..3_000f })
        val turns = drawn.zipWithNext { a, b -> b - a }.filter { it < 0 }
        assertEquals(2, turns.size)
        assertTrue("$turns", turns.all { it < -1_900f })
    }

    @Test
    fun aPlayerFarOffIsJumpedToOnlyOnceItStaysThere() {
        val glide = SeekGlide(start = 1_000f)

        fun at(frame: Long) = glide.at(frame, reported = 30_000f + frame, end = 60_000f, speed = 1f)

        assertEquals(1_000f, at(0), 0f)
        assertTrue(at(392) < 2_000f)
        assertEquals(30_400f, at(400), 0f)
    }

    /**
     * Serj on 2.26, at 2×: the card "stutters for a second" as a play ends. Readings trailing far behind at the end
     * never pull the thumb back: it reaches the end and waits there.
     */
    @Test
    fun theThumbWaitsAtTheEndForATrailingPlayer() {
        val glide = SeekGlide(start = 9_800f)
        val drawn = (0L until 100).map { it * FRAME_MS }.map { frame ->
            glide.at(frame, reported = 7_300f + frame / 50 * 100f, end = 10_000f, speed = 2f)
        }
        assertTrue(drawn.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(10_000f, drawn.last(), 0f)
    }

    /** A short recording is drawn every frame; a long one waits, but never so long that the time counts unevenly. */
    @Test
    fun aLongRecordingIsDrawnNoOftenerThanItShows() {
        assertEquals(2L, glideWaitMs(durationMs = 5_000, trackPx = 1_000, speed = 1f))
        assertEquals(30L, glideWaitMs(durationMs = 60_000, trackPx = 1_000, speed = 1f))
        assertEquals(15L, glideWaitMs(durationMs = 60_000, trackPx = 1_000, speed = 2f))
        assertEquals(50L, glideWaitMs(durationMs = 3_600_000, trackPx = 1_000, speed = 1f))
        assertEquals(0L, glideWaitMs(durationMs = 60_000, trackPx = 0, speed = 1f))
    }
}
