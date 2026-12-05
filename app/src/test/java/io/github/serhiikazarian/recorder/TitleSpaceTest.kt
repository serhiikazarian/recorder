package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.slideMs
import io.github.serhiikazarian.recorder.ui.slideStep
import io.github.serhiikazarian.recorder.ui.titleRest
import org.junit.Assert.assertEquals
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

    /** From any way down, one slide: guessed or read, its steps take it all the way, the last one too (2.58). */
    @Test
    fun theStepsCoverTheWholeWay() {
        var way = 9_000f
        var before = 1f
        for (frame in 1..60) {
            val left = 1f - frame / 60f
            way -= slideStep(way, left, before)
            before = left
        }
        assertEquals(0f, way, 0.01f)
        assertEquals(0f, slideStep(way = 500f, left = 0f, before = 0f))
    }

    /** Each row on the way adds the same time, so however long the way the rows pass no faster (2.59). */
    @Test
    fun everyRowOnTheWayAddsTheSameTime() {
        assertTrue(slideMs(rows = 2f) < slideMs(rows = 9f))
        assertEquals(slideMs(rows = 30f) - slideMs(rows = 20f), slideMs(rows = 20f) - slideMs(rows = 10f))
        assertEquals(slideMs(rows = 0f), slideMs(rows = -3f))
    }

    /** Only past the longest slide do rows have to pass faster: under 110 a second up to 100 rows down. */
    @Test
    fun theLongestSlideStillKeepsItsPaceForAHundredRows() {
        assertEquals(2_000, slideMs(rows = 500f))
        // EaseSlide's top speed is 2.18 times its average.
        assertTrue(2.18f * 100f / (slideMs(rows = 100f) / 1000f) < 110f)
    }
}
