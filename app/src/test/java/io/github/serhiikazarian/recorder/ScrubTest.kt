package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The fake scrub sound's grains (1.60 to 1.67): their number follows the distance, their pitch the speed. */
class ScrubTest {
    /** A finger that has just touched the bar at 0, at [now] ms. */
    private fun touched(now: Long = 1_000) = ScrubGrains().also { assertNull(it.next(0f, now)) }

    @Test
    fun theTouchItselfIsQuiet() {
        assertNull(ScrubGrains().next(0.5f, 1_000))
    }

    @Test
    fun aNudgeUnderAFiftiethOfTheBarStaysQuiet() {
        val grains = touched()
        assertNull(grains.next(0.01f, 1_040))
        assertNull(grains.next(0.019f, 1_080))
        assertNotNull(grains.next(0.02f, 1_120))
    }

    @Test
    fun grainsNeverCrowdCloserThanTheirLength() {
        val grains = touched()
        assertNull(grains.next(0.3f, 1_020))
        assertNotNull(grains.next(0.3f, 1_040))
    }

    @Test
    fun aRestStartsCountingAfreshAndQuietly() {
        val grains = touched()
        assertNull(grains.next(0.5f, 1_300))
        assertNull(grains.next(0.51f, 1_340))
        assertNotNull(grains.next(0.53f, 1_380))
    }

    @Test
    fun theFasterTheFingerTheHigherTheGrainUpToAnOctave() {
        // A tenth of the bar in a tenth of a second is a whole bar a second: half an octave up.
        assertEquals(1.5f, touched().next(0.1f, 1_100)!!, 0.001f)
        assertEquals(2f, touched().next(0.5f, 1_040)!!, 0f)
    }
}
