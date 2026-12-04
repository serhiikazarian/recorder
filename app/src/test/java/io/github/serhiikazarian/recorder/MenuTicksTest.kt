package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.MenuTicks
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuTicksTest {
    private fun menu() = MenuTicks<String>().apply {
        place("a", 0f, 48f)
        place("b", 48f, 96f)
        place("c", 104f, 152f)
    }

    /** One tick for each item reached, none for the one the finger came down on or for moves within an item. */
    @Test
    fun aDragTicksOncePerItem() {
        val ticks = menu()
        val path = listOf(10f, 30f, 50f, 70f, 100f, 110f, 150f)
        assertEquals(listOf(false, false, true, false, false, true, false), path.map { ticks.moved(it, true) })
    }

    @Test
    fun goingBackTicksAndALiftStartsAfresh() {
        val ticks = menu()
        ticks.moved(10f, true)
        assertEquals(true, ticks.moved(60f, true))
        assertEquals(true, ticks.moved(20f, true))
        ticks.lifted()
        assertEquals(false, ticks.moved(60f, true))
    }

    /** The shade and the tick go together: the item the finger is on changes exactly when it ticks. */
    @Test
    fun theItemUnderTheFingerIsTheOneLetGoOn() {
        val ticks = menu()
        ticks.moved(10f, true)
        assertEquals("a", ticks.current)
        ticks.moved(60f, true)
        assertEquals("b", ticks.current)
        ticks.moved(100f, true)
        assertEquals("b", ticks.current)
        assertEquals("b", ticks.lifted())
        assertEquals(null, ticks.current)
    }

    /** Off the menu no item is held, so letting go there chooses nothing; coming back ticks again. */
    @Test
    fun offTheMenuNothingIsChosen() {
        val ticks = menu()
        ticks.moved(60f, true)
        assertEquals(false, ticks.moved(60f, false))
        assertEquals(null, ticks.current)
        assertEquals(true, ticks.moved(60f, true))
        ticks.moved(200f, false)
        assertEquals(null, ticks.lifted())
    }

    /** An item that left the menu under the finger can't be chosen. */
    @Test
    fun aForgottenItemIsNotChosen() {
        val ticks = menu()
        ticks.moved(10f, true)
        ticks.forget("a")
        assertEquals(null, ticks.lifted())
    }
}
