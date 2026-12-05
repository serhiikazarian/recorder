package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.nearTop
import io.github.serhiikazarian.recorder.ui.slideMs
import io.github.serhiikazarian.recorder.ui.titleRest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the list rests once let go in the empty space above the title (2.08). */
class TitleSpaceTest {
    @Test
    fun letGoPartWayItGoesToTheNearerEnd() {
        assertEquals(0f, titleRest(end = 40f, space = 600f))
        assertEquals(0f, titleRest(end = 300f, space = 600f))
        assertEquals(600f, titleRest(end = 301f, space = 600f))
        assertEquals(600f, titleRest(end = 599f, space = 600f))
    }

    @Test
    fun atTheTopOrPastTheSpaceItStopsByItself() {
        assertEquals(null, titleRest(end = 0f, space = 600f))
        assertEquals(null, titleRest(end = -80f, space = 600f))
        assertEquals(null, titleRest(end = 600f, space = 600f))
        assertEquals(null, titleRest(end = 2_400f, space = 600f))
    }

    /** Sideways there is no space, and a list too short to scroll has none to cross. */
    @Test
    fun withNoSpaceNothingSnaps() {
        assertEquals(null, titleRest(end = 0f, space = 0f))
        assertEquals(null, titleRest(end = 120f, space = 0f))
    }

    /** Only from near its top does the list slide all the way there to show a new card (2.56). */
    @Test
    fun onlyWithinHalfAScreenfulItSlidesAllTheWay() {
        assertTrue(nearTop(first = 1, shown = 9))
        assertTrue(nearTop(first = 4, shown = 9))
        assertFalse(nearTop(first = 5, shown = 9))
        assertFalse(nearTop(first = 200, shown = 9))
        assertFalse(nearTop(first = 1, shown = 0))
    }

    @Test
    fun aLongerSlideTakesLongerUpToAScreenful() {
        val short = slideMs(way = 300f, screen = 3_000)
        val long = slideMs(way = 3_000f, screen = 3_000)
        assertTrue(short < slideMs(way = 1_500f, screen = 3_000))
        assertTrue(slideMs(way = 1_500f, screen = 3_000) < long)
        assertEquals(long, slideMs(way = 9_000f, screen = 3_000))
        assertEquals(long, slideMs(way = 100f, screen = 0))
    }
}
