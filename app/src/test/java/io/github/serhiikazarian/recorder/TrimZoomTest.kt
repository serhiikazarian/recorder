package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.TrimView
import io.github.serhiikazarian.recorder.ui.WaveDetail
import io.github.serhiikazarian.recorder.ui.framedView
import io.github.serhiikazarian.recorder.ui.merged
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pinch zoom on the trim bar ([TrimView]) and the waveform it draws at each zoom ([WaveDetail]). */
class TrimZoomTest {
    private val minute = 60_000f

    @Test
    fun theFingersMiddleStaysPut() {
        val view = TrimView(0f, minute).pinched(focusMs = 15_000f, factor = 2f, panMs = 0f, duration = minute)
        assertEquals(30_000f, view.span, 0.01f)
        // A quarter of the way across before, a quarter after.
        assertEquals(7_500f, view.start, 0.01f)
    }

    @Test
    fun zoomStopsAtEightTimes() {
        val view = TrimView(0f, minute).pinched(focusMs = 30_000f, factor = 100f, panMs = 0f, duration = minute)
        assertEquals(minute / 8, view.span, 0.01f)
    }

    /** Serj: "not our goal to be like nuclear timer". A short recording stops at two seconds in view. */
    @Test
    fun aShortRecordingNeverZoomsPastTwoSeconds() {
        val view = TrimView(0f, 6_000f).pinched(focusMs = 3_000f, factor = 100f, panMs = 0f, duration = 6_000f)
        assertEquals(2_000f, view.span, 0.01f)
        val tiny = TrimView(0f, 1_500f).pinched(focusMs = 700f, factor = 100f, panMs = 0f, duration = 1_500f)
        assertEquals(1_500f, tiny.span, 0.01f)
    }

    @Test
    fun neverWiderThanTheRecordingNorPastEitherEnd() {
        val out = TrimView(20_000f, 10_000f).pinched(focusMs = 25_000f, factor = 0.01f, panMs = 0f, duration = minute)
        assertEquals(TrimView(0f, minute), out)
        val panned = TrimView(40_000f, 10_000f).pinched(focusMs = 45_000f, factor = 1f, panMs = -30_000f, minute)
        assertEquals(50_000f, panned.start, 0.01f)
    }

    @Test
    fun nearlyAllOutSnapsBack() {
        assertTrue(TrimView(0f, 50_000f).snapsBack(minute))
        assertFalse(TrimView(0f, 40_000f).snapsBack(minute))
    }

    @Test
    fun theDetailGrowsInStepsAsItZoomsIn() {
        val coarse = FloatArray(90)
        val fine = FloatArray(720) { it / 720f }
        val detail = WaveDetail(coarse, fine)
        assertSame(coarse, detail.at(1.9f))
        assertEquals(180, detail.at(2f).size)
        assertEquals(360, detail.at(5f).size)
        assertEquals(720, detail.at(8f).size)
        assertSame(coarse, WaveDetail(coarse, null).at(8f))
    }

    @Test
    fun mergedSlicesKeepTheLoudest() {
        assertArrayEquals(floatArrayOf(0.5f, 0.9f), merged(floatArrayOf(0.1f, 0.5f, 0.9f, 0.2f), 2), 0f)
    }

    /** Let go on its empty end, a handle sits at the bar's side: the start one left, the end one right. */
    @Test
    fun aSnappedHandleIsFramedAtItsSide() {
        val left = framedView(3_000f, end = false, zoom = 4f, duration = minute)
        assertEquals(3_000f, left.start, 0.01f)
        assertEquals(15_000f, left.span, 0.01f)
        val right = framedView(55_000f, end = true, zoom = 4f, duration = minute)
        assertEquals(55_000f, right.start + right.span, 0.01f)
    }

    /** Near the far end there is not a quarter left to show: the view stops at the recording's end. */
    @Test
    fun aFramedViewNeverPassesTheRecordingsEnds() {
        val late = framedView(50_000f, end = false, zoom = 4f, duration = minute)
        assertEquals(minute, late.start + late.span, 0.01f)
        val short = framedView(1_000f, end = false, zoom = 4f, duration = 4_000f)
        assertEquals(2_000f, short.span, 0.01f) // never under two seconds
    }
}
