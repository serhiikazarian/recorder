package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.MenuTicks
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuTicksTest {
    private fun menu() = MenuTicks().apply {
        place("a", 0f, 48f)
        place("b", 48f, 96f)
        place("c", 104f, 152f)
    }

    /** One tick for each item reached, none for the one the finger came down on or for moves within an item. */
    @Test
    fun aDragTicksOncePerItem() {
        val ticks = menu()
        val path = listOf(10f, 30f, 50f, 70f, 100f, 110f, 150f)
        assertEquals(listOf(false, false, true, false, false, true, false), path.map(ticks::moved))
    }

    @Test
    fun goingBackTicksAndALiftStartsAfresh() {
        val ticks = menu()
        ticks.moved(10f)
        assertEquals(true, ticks.moved(60f))
        assertEquals(true, ticks.moved(20f))
        ticks.lifted()
        assertEquals(false, ticks.moved(60f))
    }
}
