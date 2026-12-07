package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The edges of a play ([PlayRules]): the loop, the trim preview's end handle, the end of the recording. */
class PlayRulesTest {
    @Test
    fun theTrimPreviewNeverLeavesTheLoopToThePhone() {
        assertTrue(PlayRules.repeats(looped = true, previewing = false))
        assertFalse("the preview turns at the end handle itself", PlayRules.repeats(looped = true, previewing = true))
        assertFalse(PlayRules.repeats(looped = false, previewing = false))
    }

    /** 2.27: the phone's own word that a play ended came late at 2×, and the card waited on it. */
    @Test
    fun aPlayReadAtItsEndIsLetGo() {
        assertTrue(PlayRules.playedToEnd(60_000, 60_000, repeats = false, previewing = false))
        assertTrue(PlayRules.playedToEnd(60_040, 60_000, repeats = false, previewing = false))
        assertFalse(PlayRules.playedToEnd(59_990, 60_000, repeats = false, previewing = false))
    }

    @Test
    fun aLoopedPlayOrATrimPreviewIsNeverLetGoAtTheEnd() {
        assertFalse(PlayRules.playedToEnd(60_000, 60_000, repeats = true, previewing = false))
        assertFalse(PlayRules.playedToEnd(60_000, 60_000, repeats = false, previewing = true))
    }

    @Test
    fun anUnknownLengthNeverEndsAPlay() {
        assertFalse(PlayRules.playedToEnd(5_000, 0, repeats = false, previewing = false))
    }

    /**
     * 2.46: only a play to its own end put the speed back, so one chosen once played every recording after it
     * (Serj on 2.45: "I turn on track and it unexpectedly goes 1.5").
     */
    @Test
    fun aSpeedNeverOutlivesItsRecording() {
        assertEquals("paused, then another played", 1f, PlayRules.speedOnTurn(1.5f, held = 7, next = 8), 0f)
        assertEquals("put away, trimmed, recorded over", 1f, PlayRules.speedOnTurn(1.5f, held = 7, next = null), 0f)
        assertEquals("Trim closed before a preview", 1f, PlayRules.speedOnTurn(1.5f, held = null, next = null), 0f)
    }

    /** The whole of Serj's case: 1.5× chosen on a looped recording, which never ends, then another one played. */
    @Test
    fun aLoopedRecordingsSpeedIsNotTheNextOnes() {
        var speed = 1f
        speed = PlayRules.speedOnTurn(speed, held = null, next = 7) // the looped one opens
        repeat(2) { speed = nextSpeed(speed) } // two taps on the pill
        assertEquals(1.5f, speed, 0f)
        speed = PlayRules.speedOnTurn(speed, held = 7, next = 8) // paused; the overdub made over it is played
        assertEquals(1f, speed, 0f)
    }

    @Test
    fun aSpeedChosenInTrimBeforeItsFirstPreviewIsThePreviews() {
        assertEquals(1.5f, PlayRules.speedOnTurn(1.5f, held = null, next = 7), 0f)
    }

    @Test
    fun aSeekStaysWithinTheRecordingOnceItIsOpen() {
        assertEquals(60_000L, PlayRules.seekTarget(75_000, prepared = true, durationMs = 60_000))
        assertEquals(0L, PlayRules.seekTarget(-10, prepared = true, durationMs = 60_000))
        assertEquals("the length is unsure until then", 75_000L, PlayRules.seekTarget(75_000, false, 60_000))
        assertEquals(0L, PlayRules.seekTarget(-10, prepared = false, durationMs = 60_000))
    }

    @Test
    fun beforeTheEndHandleThePreviewChecksAgainJustWhenItGetsThere() {
        val check = PlayRules.atWindowEnd(positionMs = 7_000, endMs = 9_000, fromMs = 2_000, looped = false, speed = 1f)
        assertEquals(WindowCheck(turnToMs = null, waitMs = 2_000), check)
        val fast = PlayRules.atWindowEnd(positionMs = 7_000, endMs = 9_000, fromMs = 2_000, looped = false, speed = 2f)
        assertEquals("twice as fast, half the wait", 1_000L, fast.waitMs)
    }

    @Test
    fun atTheEndHandleThePreviewPauses() {
        val check = PlayRules.atWindowEnd(positionMs = 9_000, endMs = 9_000, fromMs = 2_000, looped = false, speed = 1f)
        assertEquals(WindowCheck(turnToMs = null, waitMs = null), check)
    }

    /** 2.31: a looped preview turns at the end handle back to the start one, then waits the whole window. */
    @Test
    fun aLoopedPreviewTurnsBackToTheStartHandle() {
        val check = PlayRules.atWindowEnd(positionMs = 9_010, endMs = 9_000, fromMs = 2_000, looped = true, 1.5f)
        assertEquals(WindowCheck(turnToMs = 2_000, waitMs = 4_666), check)
    }

    @Test
    fun theWaitIsNeverZero() {
        val check = PlayRules.atWindowEnd(positionMs = 8_999, endMs = 9_000, fromMs = 2_000, looped = false, speed = 2f)
        assertEquals(1L, check.waitMs)
    }

    /** 3.04: leaving 1× rebuilt the phone's sound path with a click (Serj: "short clipping"). */
    @Test
    fun onlyLeavingNormalSpeedDips() {
        assertTrue(PlayRules.rebuildsOnSpeed(1f, 1.3f))
        assertFalse(PlayRules.rebuildsOnSpeed(1.3f, 1.5f))
        assertFalse(PlayRules.rebuildsOnSpeed(2f, 1f))
    }

    @Test
    fun theDipSetsTheSpeedInTheQuietAndComesBackToFull() {
        val steps = generateSequence(0) { it + 1 }.takeWhile { PlayRules.dipVolume(it) != null }.toList()
        val volumes = steps.map { PlayRules.dipVolume(it)!! }
        assertTrue("starts at full", volumes.first() == 1f)
        assertEquals("one speed change per dip", 1, steps.count(PlayRules::speedsAt))
        val at = steps.single(PlayRules::speedsAt)
        assertTrue("quiet when the speed is set and the step before", volumes[at - 1] == 0f && volumes[at] == 0f)
        assertTrue("never louder than full", volumes.all { it in 0f..1f })
        assertTrue("short", steps.size * DIP_STEP_MS < 500)
        assertTrue("ends close to full", volumes.last() > 0.8f)
        assertTrue("then full", PlayRules.dipVolume(steps.size) == null)
    }
}
