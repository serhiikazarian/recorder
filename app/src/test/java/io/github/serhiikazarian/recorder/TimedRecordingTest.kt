package io.github.serhiikazarian.recorder

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The timed recording dial (1.87): turning, stops, the free timer's minutes, the 5-hour cap, the double tap. */
class TimedRecordingTest {
    @Test
    fun anglesRunClockwiseFromTwelve() {
        assertEquals(0f, dialAngle(0f, -10f), 0.01f)
        assertEquals(90f, dialAngle(10f, 0f), 0.01f)
        assertEquals(-90f, dialAngle(-10f, 0f), 0.01f)
        assertEquals(180f, abs(dialAngle(0f, 10f)), 0.01f)
    }

    @Test
    fun aTurnAcrossSixOClockIsShortNotAlmostAWholeRound() {
        assertEquals(20f, dialTurn(170f, -170f), 0.01f)
        assertEquals(-20f, dialTurn(-170f, 170f), 0.01f)
        assertEquals(5f, dialTurn(10f, 15f), 0.01f)
    }

    @Test
    fun theKnobRestsOnTheNearestStop() {
        assertEquals(0, nearestStop(-170f))
        assertEquals(1, nearestStop(-110f))
        assertEquals(3, nearestStop(10f))
        assertEquals(5, nearestStop(90f))
        assertEquals(OTHER_STOP, nearestStop(140f))
    }

    @Test
    fun thePresetDialGivesOnlyALittlePastItsEnds() {
        assertTrue(presetAngle(-400f) > -180f)
        assertTrue(presetAngle(400f) < 180f)
        assertEquals(0f, presetAngle(0f), 0f)
    }

    @Test
    fun everyQuickChoiceHasItsStopAndOtherComesLast() {
        assertEquals(PRESET_MINUTES.size + 1, DIAL_STOPS.size)
        assertEquals(PRESET_MINUTES.size, OTHER_STOP)
    }

    @Test
    fun theFreeTimerStartsAtAnHourWithThePointerAtTwelve() {
        assertEquals(360f, OTHER_START_MINUTES * DEGREES_PER_MINUTE, 0f)
    }

    @Test
    fun theFreeTimerAddsAnHourARoundAndHoldsBetweenAMinuteAndFiveHours() {
        assertEquals(60, freeMinutes(360f))
        assertEquals(85, freeMinutes(85 * 6f + 2f))
        assertEquals(1, freeMinutes(freeAngle(-100f)))
        assertEquals(300, freeMinutes(freeAngle(99_999f)))
    }

    @Test
    fun everyRecordingStopsAtFiveHours() {
        assertEquals(5 * 3_600_000L, MAX_RECORDING_MS)
        assertEquals(1_000L, timeLeft(MAX_RECORDING_MS, MAX_RECORDING_MS - 1_000))
        assertEquals(0L, timeLeft(60_000, 61_000))
    }

    @Test
    fun aQuickSecondTapOpensTheDialOnce() {
        val tap = SecondTap()
        tap.started(1_000)
        assertTrue(tap.isSecond(1_250, 300))
        assertFalse(tap.isSecond(1_300, 300))
    }

    @Test
    fun aLaterTapJustStops() {
        val tap = SecondTap()
        tap.started(1_000)
        assertFalse(tap.isSecond(1_400, 300))
        assertFalse(SecondTap().isSecond(1_000, 300))
    }
}
