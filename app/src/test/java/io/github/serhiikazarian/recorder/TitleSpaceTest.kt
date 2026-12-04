package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.titleRest
import org.junit.Assert.assertEquals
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
}
