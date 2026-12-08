package io.github.serhiikazarian.recorder

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The timed recording dial (1.87; half a dial since 1.92): turning, stops, the free timer, the 5-hour cap. */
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
        assertEquals(1, nearestStop(-50f))
        assertEquals(3, nearestStop(5f))
        assertEquals(5, nearestStop(45f))
        assertEquals(OTHER_STOP, nearestStop(140f))
    }

    @Test
    fun theKnobHoldsItsStopUntilClearlyPastHalfway() {
        assertEquals(3, heldStop(3, 14f))
        assertEquals(4, heldStop(3, 16f))
        // Back the same way it stays on the new stop: no flicker at the edge.
        assertEquals(4, heldStop(4, 10f))
        assertEquals(3, heldStop(4, 8f))
        assertEquals(5, heldStop(3, 47f))
    }

    @Test
    fun aTurnNearTheMiddleOfTheKnobCountsForLess() {
        assertEquals(40f, calmTurn(40f, 1.4f), 0.01f)
        assertEquals(20f, calmTurn(40f, 0.5f), 0.01f)
        assertEquals(0f, calmTurn(180f, 0f), 0.01f)
    }

    @Test
    fun thePresetDialGivesOnlyALittlePastItsEndsAndStaysInTheTopHalf() {
        assertTrue(presetAngle(-400f) > -90f)
        assertTrue(presetAngle(400f) < 90f)
        assertEquals(0f, presetAngle(0f), 0f)
    }

    @Test
    fun everyQuickChoiceHasItsStopAndOtherComesLast() {
        assertEquals(PRESET_MINUTES.size + 1, DIAL_STOPS.size)
        assertEquals(PRESET_MINUTES.size, OTHER_STOP)
    }

    @Test
    fun theFreeTimerAddsAnHourAHalfTurnAndHoldsBetweenAMinuteAndFiveHours() {
        assertEquals(60, freeMinutes(180f))
        assertEquals(85, freeMinutes(85 * DEGREES_PER_MINUTE + 1f))
        assertEquals(1, freeMinutes(freeAngle(-100f)))
        assertEquals(300, freeMinutes(freeAngle(99_999f)))
    }

    @Test
    fun theFreeTimerHoldsItsMinuteUntilClearlyPastHalfway() {
        assertEquals(60, heldMinute(60, 60.6f * DEGREES_PER_MINUTE))
        assertEquals(61, heldMinute(60, 60.8f * DEGREES_PER_MINUTE))
        assertEquals(61, heldMinute(61, 60.4f * DEGREES_PER_MINUTE))
        assertEquals(60, heldMinute(61, 60.2f * DEGREES_PER_MINUTE))
        assertEquals(1, heldMinute(2, freeAngle(-100f)))
    }

    @Test
    fun aFastSweepTicksButDoesNotBuzz() {
        val ticks = DialTicks()
        assertTrue(ticks.due(1_000))
        assertFalse(ticks.due(1_010))
        assertTrue(ticks.due(1_040))
    }

    @Test
    fun everyRecordingStopsAtFiveHours() {
        assertEquals(5 * 3_600_000L, MAX_RECORDING_MS)
        assertEquals(1_000L, timeLeft(MAX_RECORDING_MS, MAX_RECORDING_MS - 1_000))
        assertEquals(0L, timeLeft(60_000, 61_000))
    }

    @Test
    fun theFiveHourLimitKnocksOnceUntilTheKnobIsTurnedBack() {
        val limit = FREE_HIGH
        assertFalse(atDialEnd(free = true, was = false, wanted = limit)) // reaching 5 hours is a minute's click
        assertTrue(atDialEnd(free = true, was = false, wanted = limit + 1f)) // pushing past it knocks
        assertTrue(atDialEnd(free = true, was = true, wanted = limit - 1f)) // a shaky finger stays on it
        assertFalse(atDialEnd(free = true, was = true, wanted = limit - DEGREES_PER_MINUTE - 0.1f)) // turned back
    }

    @Test
    fun oneMinuteKnocksLikeFiveHours() {
        assertFalse(atDialEnd(free = true, was = false, wanted = FREE_LOW)) // reaching 1 minute is a minute's click
        assertTrue(atDialEnd(free = true, was = false, wanted = FREE_LOW - 1f))
        assertTrue(atDialEnd(free = true, was = true, wanted = FREE_LOW + 1f))
        assertFalse(atDialEnd(free = true, was = true, wanted = FREE_LOW + DEGREES_PER_MINUTE + 0.1f))
        val first = presetAngle(-999f) // the quick choices, turned past 1 minute as far as they give
        assertFalse(atDialEnd(free = false, was = false, wanted = first))
        assertTrue(atDialEnd(free = false, was = false, wanted = first - 1f))
        assertFalse(atDialEnd(free = false, was = false, wanted = presetAngle(999f) + 1f)) // Other is no end
    }
}
