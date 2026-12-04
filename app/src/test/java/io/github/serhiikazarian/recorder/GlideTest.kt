package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.PlayheadGlide
import io.github.serhiikazarian.recorder.ui.glideWaitMs
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One frame of a 120 Hz screen, near enough. */
private const val FRAME_MS = 8L

/** The playhead's glide between the player's steps: the seek bar's thumb and Trim's dot. */
class GlideTest {
    /** Where each frame draws the playhead, a frame every [FRAME_MS], the player read every 50 ms at [speed]. */
    private fun frames(speed: Float): List<Float> {
        val glide = PlayheadGlide()
        return (0L until 250).map { it * FRAME_MS }.map { frame ->
            glide.at(frame, reported = frame / 50 * 50 * speed, end = 60_000f, speed = speed)
        }
    }

    /** Up to 2.11 the thumb moved in the player's steps, 20 a second; now each frame moves it by a frame of sound. */
    @Test
    fun theThumbMovesEvenlyBetweenThePlayersSteps() {
        for (speed in listOf(1f, 1.3f, 2f)) {
            val steps = frames(speed).zipWithNext { a, b -> (b - a) / speed }
            assertTrue("at $speed×: $steps", steps.all { abs(it - FRAME_MS) < 1f })
        }
    }

    @Test
    fun theThumbKeepsUpWithFasterPlayback() {
        assertEquals(249 * FRAME_MS * 2f, frames(speed = 2f).last(), 20f)
    }

    @Test
    fun aSeekIsJumpedAtOnce() {
        val glide = PlayheadGlide()
        glide.at(0, reported = 1_000f, end = 60_000f)
        assertEquals(30_000f, glide.at(FRAME_MS, reported = 30_000f, end = 60_000f), 0f)
        assertEquals(2_000f, glide.at(2 * FRAME_MS, reported = 2_000f, end = 60_000f), 0f)
    }

    /** Serj on 2.12: "When changing playback speed ползунок немного скачет назад иногда". The phone misreads then. */
    @Test
    fun aChangeOfSpeedNeverTakesTheThumbBack() {
        val glide = PlayheadGlide()
        var sound = 0f
        val drawn = (0L until 300).map { it * FRAME_MS }.map { frame ->
            val speed = if (frame < 1_000) 1f else 1.3f
            // For 400 ms after the change the player reads 300 ms behind the sound.
            val misread = if (frame in 1_000 until 1_400) 300f else 0f
            glide.at(frame, reported = sound - misread, end = 60_000f, speed = speed).also { sound += FRAME_MS * speed }
        }
        assertTrue("$drawn", drawn.zipWithNext().all { (a, b) -> b > a })
        assertEquals(sound, drawn.last(), 20f)
    }

    /** A player a little behind the thumb, as after a seek, is waited for: the thumb goes on slowly, never back. */
    @Test
    fun aPlayerALittleBehindIsWaitedFor() {
        val glide = PlayheadGlide()
        val drawn = (0L until 200).map { it * FRAME_MS }.map { frame ->
            glide.at(frame, reported = frame - if (frame < 400) 0f else 200f, end = 60_000f)
        }
        assertTrue("$drawn", drawn.zipWithNext().all { (a, b) -> b > a })
        assertEquals(199 * FRAME_MS - 200f, drawn.last(), 20f)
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
