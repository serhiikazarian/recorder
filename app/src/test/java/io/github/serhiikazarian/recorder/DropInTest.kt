package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.dropRowHeight
import org.junit.Assert.assertEquals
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
}
