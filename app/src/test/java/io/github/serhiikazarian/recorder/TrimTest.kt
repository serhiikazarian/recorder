package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.DotTicks
import io.github.serhiikazarian.recorder.ui.Grip
import io.github.serhiikazarian.recorder.ui.MIN_LENGTH_MS
import io.github.serhiikazarian.recorder.ui.gripAt
import io.github.serhiikazarian.recorder.ui.moveHandle
import io.github.serhiikazarian.recorder.ui.tagShownAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lossless cut, the note that makes it crash-safe, and the trim bar's handles. */
class TrimTest {
    @Test
    fun framesInsideTheCutStartAtZero() {
        assertEquals(0L, cutTime(2_000_000, startUs = 2_000_000, endUs = 5_000_000))
        assertEquals(1_500_000L, cutTime(3_500_000, startUs = 2_000_000, endUs = 5_000_000))
        assertEquals(3_000_000L, cutTime(5_000_000, startUs = 2_000_000, endUs = 5_000_000))
    }

    @Test
    fun framesOutsideTheCutAreLeftOut() {
        assertNull(cutTime(1_999_999, startUs = 2_000_000, endUs = 5_000_000))
        assertNull(cutTime(5_000_001, startUs = 2_000_000, endUs = 5_000_000))
    }

    @Test
    fun trimNoteSurvivesBeingWrittenDown() {
        val note = TrimNote("content://media/external/audio/media/42", "trim123.m4a")
        assertEquals(note, TrimNote.decode(note.encode()))
    }

    @Test
    fun aDamagedTrimNoteIsIgnored() {
        assertNull(TrimNote.decode(""))
        assertNull(TrimNote.decode("trim123.m4a"))
        assertNull(TrimNote.decode("\ncontent://x/1"))
    }

    @Test
    fun aTouchTakesTheNearestPart() {
        val range = 10_000f..50_000f
        assertEquals(Grip.Start, gripAt(12_000f, range, dotMs = null))
        assertEquals(Grip.End, gripAt(45_000f, range, dotMs = null))
        assertEquals(Grip.Dot, gripAt(29_000f, range, dotMs = 30_000f))
        assertEquals(Grip.Start, gripAt(29_000f, range, dotMs = null))
    }

    @Test
    fun aHandleWinsOverTheDotOnATie() {
        val range = 10_000f..50_000f
        assertEquals(Grip.Start, gripAt(10_000f, range, dotMs = 10_000f))
        assertEquals(Grip.End, gripAt(50_000f, range, dotMs = 50_000f))
    }

    @Test
    fun handlesStayInsideTheRecordingAndApart() {
        val range = 10_000f..50_000f
        assertEquals(0f..50_000f, moveHandle(Grip.Start, -500f, range, duration = 60_000f))
        assertEquals(10_000f..60_000f, moveHandle(Grip.End, 70_000f, range, duration = 60_000f))
        assertEquals(50_000f - MIN_LENGTH_MS..50_000f, moveHandle(Grip.Start, 55_000f, range, duration = 60_000f))
        assertEquals(10_000f..10_000f + MIN_LENGTH_MS, moveHandle(Grip.End, 0f, range, duration = 60_000f))
    }

    @Test
    fun theTimeTagShowsOnlyBetweenTheHandles() {
        assertTrue(tagShownAt(30_000, startMs = 10_000, endMs = 50_000))
        // Stopped at the end handle, or about to play again from the start one.
        assertFalse(tagShownAt(50_000, startMs = 10_000, endMs = 50_000))
        assertFalse(tagShownAt(50_030, startMs = 10_000, endMs = 50_000))
        assertFalse(tagShownAt(49_950, startMs = 10_000, endMs = 50_000))
        assertFalse(tagShownAt(10_000, startMs = 10_000, endMs = 50_000))
        assertFalse(tagShownAt(0, startMs = 0, endMs = 50_000))
    }

    @Test
    fun aTrimmedLengthHoldsUntilMediaStoreCatchesUp() {
        // MediaStore still has the length from before the trim: the trimmed one is listed.
        assertTrue(lengthOutdated(storedMs = 120_000, trimmedMs = 45_000))
        // It has read the trimmed file; a few milliseconds' difference in rounding is the same length.
        assertFalse(lengthOutdated(storedMs = 45_000, trimmedMs = 45_000))
        assertFalse(lengthOutdated(storedMs = 45_021, trimmedMs = 45_000))
    }

    /** Serj's choice in 1.58: the dragged dot ticks once on each arrival at a handle, not while it stays. */
    @Test
    fun theDotTicksOnArrivingAtAHandle() {
        val range = 10_000f..50_000f
        val ticks = DotTicks()
        assertFalse(ticks.movedTo(30_000f, range))
        assertTrue(ticks.movedTo(50_000f, range))
        assertFalse(ticks.movedTo(50_000f, range))
        assertFalse(ticks.movedTo(40_000f, range))
        assertTrue(ticks.movedTo(10_000f, range))
    }

    /** The touch has ticked already, so a dot touched on a handle does not tick again there. */
    @Test
    fun aDotTouchedOnAHandleTicksOnlyOnce() {
        assertFalse(DotTicks().movedTo(10_000f, 10_000f..50_000f))
    }
}
