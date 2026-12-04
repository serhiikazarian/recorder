package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

/** Markers set while recording, as stored and as a trim moves them. */
class MarkersTest {
    @Test
    fun storedAndReadBack() {
        val markers = listOf(0L, 14_320L, 3_600_000L)
        assertEquals(markers, decodeMarkers(encodeMarkers(markers)))
    }

    @Test
    fun unreadablePartsAreSkipped() {
        assertEquals(listOf(5L, 20L), decodeMarkers("20,x,,-3, 5"))
        assertEquals(emptyList<Long>(), decodeMarkers(""))
    }

    @Test
    fun trimKeepsOnlyMarkersInsideAndCountsFromTheNewStart() {
        val markers = listOf(1_000L, 10_000L, 20_000L, 30_000L)
        assertEquals(listOf(0L, 10_000L), markersAfterTrim(markers, 10_000L, 20_000L))
        assertEquals(markers, markersAfterTrim(markers, 0L, 60_000L))
    }
}
