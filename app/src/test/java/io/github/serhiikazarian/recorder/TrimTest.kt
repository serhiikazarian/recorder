package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.EaseWhip
import io.github.serhiikazarian.recorder.ui.EdgeHelp
import io.github.serhiikazarian.recorder.ui.EdgeSnap
import io.github.serhiikazarian.recorder.ui.EndTicks
import io.github.serhiikazarian.recorder.ui.Grip
import io.github.serhiikazarian.recorder.ui.HandleDrag
import io.github.serhiikazarian.recorder.ui.MIN_LENGTH_MS
import io.github.serhiikazarian.recorder.ui.TouchLead
import io.github.serhiikazarian.recorder.ui.edgeOf
import io.github.serhiikazarian.recorder.ui.framed
import io.github.serhiikazarian.recorder.ui.gripAt
import io.github.serhiikazarian.recorder.ui.moveHandle
import io.github.serhiikazarian.recorder.ui.notReached
import io.github.serhiikazarian.recorder.ui.onBothHandles
import io.github.serhiikazarian.recorder.ui.tagShownAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

    /** Serj, 5.11: on a very short part both handles are under the finger, and the way it moves picks one. */
    @Test
    fun aTouchOnOverlappingHandlesIsOnBoth() {
        val short = 10_000f..11_000f
        assertTrue(onBothHandles(10_500f, short, reachMs = 600f))
        assertFalse(onBothHandles(9_500f, short, reachMs = 600f))
        assertFalse(onBothHandles(30_000f, 10_000f..50_000f, reachMs = 600f))
    }

    /** Serj, 5.13: a fast handle is drawn ahead of the finger by its speed, and right at it once the finger stops. */
    @Test
    fun aDraggedGripLeadsTheFingerByItsSpeed() {
        val lead = TouchLead()
        assertEquals(100f, lead.ahead(100f, ms = 0), 0.01f)
        var ahead = 0f
        for (ms in 8L..400L step 8) ahead = lead.ahead(100f - ms, ms) // 1 px per ms to the left.
        assertEquals(-300f - 24f, ahead, 0.5f)
        // The same moment twice changes nothing; once the finger stops, the grip is right at it.
        assertEquals(ahead, lead.ahead(-300f, ms = 400), 0.01f)
        assertTrue(lead.still())
        assertEquals(-300f, lead.ahead(-300f, ms = 900), 0.01f)
        assertFalse(lead.still())
    }

    /** Drawn ahead of the finger, a handle still snaps and ticks only where the finger itself gets to. */
    @Test
    fun aLeadingHandleSnapsAndTicksOnlyWhereTheFingerIs() {
        val drag = HandleDrag(Grip.Start, 5_000f..10_000f, edge = 1_000f, duration = 10_000f)
        assertFalse(drag.moveTo(1_500f, aheadMs = 1_050f, reachMs = 100f))
        assertFalse(drag.landed)
        assertEquals(1_050f, drag.range.start)
        drag.moveTo(1_080f, aheadMs = 600f, reachMs = 100f)
        assertTrue(drag.landed)
        assertEquals(1_000f, drag.range.start)
        assertFalse(drag.moveTo(300f, aheadMs = 0f, reachMs = 100f))
        assertEquals(0f, drag.range.start)
        assertTrue(drag.moveTo(0f, aheadMs = 0f, reachMs = 100f))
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
    fun theEndTicksOnArrivingAtAHandle() {
        val range = 10_000f..50_000f
        val ticks = EndTicks()
        assertFalse(ticks.movedTo(30_000f, range))
        assertTrue(ticks.movedTo(50_000f, range))
        assertFalse(ticks.movedTo(50_000f, range))
        assertFalse(ticks.movedTo(40_000f, range))
        assertTrue(ticks.movedTo(10_000f, range))
    }

    /** Serj, 5.09: a handle ticks on reaching the recording's start or end, once, as the dot does at a handle. */
    @Test
    fun aHandleTicksOnArrivingAtTheRecordingsEnd() {
        val whole = 0f..60_000f
        val ticks = EndTicks()
        assertFalse(ticks.movedTo(60_000f, whole))
        assertFalse(ticks.movedTo(20_000f, whole))
        assertTrue(ticks.movedTo(0f, whole))
        assertFalse(ticks.movedTo(0f, whole))
    }

    /** The touch has ticked already, so a dot touched on a handle does not tick again there. */
    @Test
    fun aDotTouchedOnAHandleTicksOnlyOnce() {
        assertFalse(EndTicks().movedTo(10_000f, 10_000f..50_000f))
    }

    @Test
    fun aHandleSnapsOntoItsEmptyEndWithinReachAndLandsOnce() {
        val snap = EdgeSnap(on = false)
        assertEquals(1_000f, snap.pull(1_000f, edge = 1_200f, reachMs = 100f))
        assertFalse(snap.landed)
        assertEquals(1_200f, snap.pull(1_150f, edge = 1_200f, reachMs = 100f))
        assertTrue(snap.landed)
        assertEquals(1_200f, snap.pull(1_280f, edge = 1_200f, reachMs = 100f))
        assertFalse(snap.landed)
        assertEquals(1_400f, snap.pull(1_400f, edge = 1_200f, reachMs = 100f))
        assertEquals(1_200f, snap.pull(1_250f, edge = 1_200f, reachMs = 100f))
        assertTrue(snap.landed)
    }

    /** Serj, 5.11: once a handle has been let go on each empty end there is, the help stops until Trim reopens. */
    @Test
    fun theHelpStopsOnceEachEmptyEndIsDealtWith() {
        val both = EmptyEdges(leadMs = 1_000, tailMs = 2_000)
        val help = EdgeHelp(duration = 10_000f)
        assertNull(help.letGo(both, Grip.Start, 500f..10_000f))
        assertNotNull(help.letGo(both, Grip.Start, 1_000f..10_000f))
        assertEquals(both, help.helping(both))
        assertNotNull(help.letGo(both, Grip.End, 1_000f..8_000f))
        assertNull(help.helping(both))
        assertNull(help.letGo(both, Grip.End, 1_000f..8_000f))

        val leadOnly = EmptyEdges(leadMs = 1_000, tailMs = 0)
        val once = EdgeHelp(duration = 10_000f)
        assertNotNull(once.letGo(leadOnly, Grip.Start, 1_000f..10_000f))
        assertNull(once.helping(leadOnly))
    }

    /** Grabbed where it already sits on its end: no second tick there. */
    @Test
    fun aHandleGrabbedOnItsEndDoesNotLandAgain() {
        val snap = EdgeSnap(on = true)
        assertEquals(1_200f, snap.pull(1_210f, edge = 1_200f, reachMs = 100f))
        assertFalse(snap.landed)
    }

    @Test
    fun withNoEmptyEndAHandleGoesWhereDragged() {
        val snap = EdgeSnap(on = false)
        assertEquals(1_150f, snap.pull(1_150f, edge = null, reachMs = 100f))
        assertFalse(snap.landed)
    }

    @Test
    fun eachHandleSnapsOnlyToItsOwnEnd() {
        assertEquals(3_000f, EmptyEdges(leadMs = 3_000, tailMs = 0).edgeOf(Grip.Start, 10_000f))
        assertNull(EmptyEdges(leadMs = 3_000, tailMs = 0).edgeOf(Grip.End, 10_000f))
        assertEquals(7_500f, EmptyEdges(leadMs = 0, tailMs = 2_500).edgeOf(Grip.End, 10_000f))
        assertNull(EmptyEdges(leadMs = 3_000, tailMs = 2_500).edgeOf(Grip.Dot, 10_000f))
    }

    /** The start dealt with: the bar shows from its handle on, the end not yet dealt with still in view (Serj). */
    @Test
    fun aDealtWithEndLeavesTheOtherInView() {
        val edges = EmptyEdges(leadMs = 3_000, tailMs = 5_000)
        val view = edges.framed(3_000f..60_000f, duration = 60_000f)
        assertEquals(3_000f, view.start)
        assertEquals(57_000f, view.span)
    }

    /** Both dealt with: the bar shows the kept part between the two handles. */
    @Test
    fun bothEndsDealtWithShowTheKeptPart() {
        val edges = EmptyEdges(leadMs = 3_000, tailMs = 5_000)
        val view = edges.framed(3_000f..55_000f, duration = 60_000f)
        assertEquals(3_000f, view.start)
        assertEquals(52_000f, view.span)
    }

    /** A take of a few seconds still shows at least two of them. */
    @Test
    fun aFramedViewIsNeverUnderTwoSeconds() {
        val view = EmptyEdges(leadMs = 2_000, tailMs = 1_600).framed(2_000f..2_400f, duration = 4_000f)
        assertEquals(2_000f, view.span)
        assertEquals(2_000f, view.start)
    }

    /** Framed by itself, the bar goes no closer than a pinch may: eight times in. */
    @Test
    fun aFramedViewIsNeverCloserThanAPinch() {
        val view = EmptyEdges(leadMs = 300_000, tailMs = 299_000).framed(300_000f..301_000f, duration = 600_000f)
        assertEquals(75_000f, view.span)
        assertEquals(300_000f, view.start)
    }

    /** Found only after a handle was moved onto or past its empty end: that end is cut already, so not marked. */
    @Test
    fun anEndItsHandleHasReachedIsNotMarked() {
        val both = EmptyEdges(leadMs = 1_000, tailMs = 2_000)
        assertSame(both, both.notReached(0f..10_000f, duration = 10_000f))
        assertSame(both, both.notReached(500f..9_000f, duration = 10_000f))
        val tailCut = both.notReached(0f..8_000f, duration = 10_000f)
        assertEquals(1_000L, tailCut?.leadMs)
        assertEquals(0L, tailCut?.tailMs)
        assertEquals(0L, both.notReached(1_000f..10_000f, duration = 10_000f)?.leadMs)
        assertNull(both.notReached(4_000f..6_000f, duration = 10_000f))
    }

    /** The waveform whips in (Serj): from nothing, past its height and back, resting exactly on it. */
    @Test
    fun theWhipOvershootsAndRestsOnItsMark() {
        assertEquals(0f, EaseWhip.transform(0f), 1e-6f)
        assertEquals(1f, EaseWhip.transform(1f), 1e-6f)
        val swing = (0..100).map { EaseWhip.transform(it / 100f) }
        assertTrue(swing.max() > 1.1f)
        assertTrue(swing.all { it >= 0f })
    }
}
