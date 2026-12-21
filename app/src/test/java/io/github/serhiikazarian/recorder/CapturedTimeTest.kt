package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

/** The recording time across pause and resume, as the screen, widget and notification show it; an overdub's fill. */
class CapturedTimeTest {
    @Test
    fun runningFromTheStart() = assertEquals(5_000L, capturedMs(0, resumedAt = 10_000, now = 15_000))

    @Test
    fun pausedKeepsWhatWasCaptured() = assertEquals(42_000L, capturedMs(42_000, resumedAt = null, now = 99_000))

    @Test
    fun resumedAddsTheNewRunToTheOldOne() =
        assertEquals(42_000L + 3_000, capturedMs(42_000, resumedAt = 100_000, now = 103_000))

    @Test
    fun aClockReadBeforeTheResumeNeverCountsBackwards() =
        assertEquals(42_000L, capturedMs(42_000, resumedAt = 100_000, now = 99_500))

    @Test
    fun aStartOnSoundAheadOfTheClockNeverShowsBelowNothing() =
        assertEquals(0L, capturedMs(-300, resumedAt = 100_000, now = 100_200))

    @Test
    fun pauseThenResumeAddsUp() {
        // 10 s recorded, paused, then 4 s more after resuming.
        val atPause = capturedMs(0, resumedAt = 1_000, now = 11_000)
        val later = capturedMs(atPause, resumedAt = 50_000, now = 54_000)
        assertEquals(14_000L, later)
    }

    @Test
    fun anOverdubsBackingFillsWithTheTake() = assertEquals(0.25f, backingShare(15_000, 60_000, loop = false), 0f)

    @Test
    fun anEndedBackingStaysFull() = assertEquals(1f, backingShare(90_000, 60_000, loop = false), 0f)

    @Test
    fun aLoopedBackingStartsOverEachTurn() = assertEquals(0.5f, backingShare(90_000, 60_000, loop = true), 0f)
}
