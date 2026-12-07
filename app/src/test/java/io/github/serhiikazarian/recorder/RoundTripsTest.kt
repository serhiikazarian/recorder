package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RoundTripsTest {
    private val trips = RoundTrips(last = 2)

    /** Swipes through [pages], one every [stepMs], and counts the times the hidden turn fires. */
    private fun swipe(pages: List<Int>, fromMs: Long = 0, stepMs: Long = 300): Int =
        pages.withIndex().count { (i, page) -> trips.landed(page, fromMs + i * stepMs) }

    private val roundTrip = listOf(1, 2, 1, 0)

    @Test
    fun threeQuickRoundTripsFireOnce() {
        assertEquals(1, swipe(roundTrip + roundTrip + roundTrip))
    }

    @Test
    fun twoRoundTripsAreNotEnough() {
        assertEquals(0, swipe(roundTrip + roundTrip))
    }

    @Test
    fun slowRoundTripsDoNotFire() {
        assertEquals(0, swipe(roundTrip + roundTrip + roundTrip, stepMs = 1_000))
    }

    @Test
    fun turningBackHalfwayDoesNotCountAsATrip() {
        assertEquals(0, swipe(listOf(1, 0) + roundTrip + roundTrip))
        assertEquals(1, swipe(roundTrip, fromMs = 2_000))
    }

    @Test
    fun aSlowStartIsForgivenOnceTheLastThreeAreQuick() {
        assertEquals(0, swipe(roundTrip, stepMs = 5_000))
        assertEquals(1, swipe(roundTrip + roundTrip + roundTrip, fromMs = 30_000))
    }

    @Test
    fun itFiresAgainOnlyAfterThreeMore() {
        assertEquals(1, swipe(roundTrip + roundTrip + roundTrip))
        assertEquals(0, swipe(roundTrip + roundTrip, fromMs = 5_000))
        assertEquals(1, swipe(roundTrip, fromMs = 7_400))
    }

    @Test
    fun oneCardHasNoTrips() {
        assertFalse(RoundTrips(last = 0).landed(0, 0))
    }
}
