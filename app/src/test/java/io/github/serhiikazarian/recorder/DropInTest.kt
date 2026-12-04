package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.dropRowHeight
import io.github.serhiikazarian.recorder.ui.sunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How much room a just-saved recording takes as it drops into the list (1.72). */
class DropInTest {
    @Test
    fun itTakesNoRoomBeforeItFalls() {
        assertEquals(0, dropRowHeight(200, progress = 0f, dropPx = 90f, started = false, landed = false))
    }

    @Test
    fun whileFallingItPushesTheRowsBelowDownAsItComes() {
        assertEquals(110, dropRowHeight(200, progress = 0f, dropPx = 90f, started = true, landed = false))
        assertEquals(155, dropRowHeight(200, progress = 0.5f, dropPx = 90f, started = true, landed = false))
        assertEquals(200, dropRowHeight(200, progress = 1f, dropPx = 90f, started = true, landed = false))
    }

    @Test
    fun onceLandedItKeepsItsFullHeightThroughTheBounces() {
        assertEquals(200, dropRowHeight(200, progress = 0.8f, dropPx = 90f, started = true, landed = true))
    }

    /** A long take's card comes down while it is saved (2.04), and leaves the fall and the bounce for the end. */
    @Test
    fun aTakeBeingSavedBringsItsCardOnlyPartOfTheWayDown() {
        assertEquals(0f, sunk(0f), 0f)
        assertEquals(sunk(1f) / 2, sunk(0.5f), 0.001f)
        assertTrue(sunk(1f) < 1f)
        assertEquals(sunk(1f), sunk(3f), 0f)
    }
}
