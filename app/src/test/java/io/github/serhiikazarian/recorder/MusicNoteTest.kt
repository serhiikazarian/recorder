package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.notePose
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The note that leaves the record button when a take starts in music mode (2.45). */
class MusicNoteTest {
    private val life = (0..100).map { notePose(it / 100f) }

    @Test
    fun itStartsUnseenAndSmallInTheMiddleOfTheButton() {
        val start = life.first()
        assertEquals(0f, start.travel, 0.001f)
        assertEquals(0f, start.alpha, 0.001f)
        assertEquals(0f, start.tilt, 0.001f)
        assertTrue(start.scale < 0.5f)
    }

    @Test
    fun itOnlyEverMovesAwayFromTheButton() {
        assertTrue(life.zipWithNext().all { (now, next) -> next.travel >= now.travel })
        assertTrue(life.last().travel > 1f)
    }

    @Test
    fun itJigglesBothWaysGentlyAndLessEachTime() {
        // Each swing's farthest lean: the tilt changes side from one swing to the next.
        val swings = mutableListOf<Float>()
        for (tilt in life.map { it.tilt }.filter { abs(it) > 0.01f }) {
            if (swings.isNotEmpty() && (swings.last() > 0f) == (tilt > 0f)) {
                if (abs(tilt) > abs(swings.last())) swings[swings.lastIndex] = tilt
            } else {
                swings += tilt
            }
        }
        assertEquals(4, swings.size)
        assertTrue(swings.all { abs(it) <= 14f })
        assertTrue(swings.zipWithNext().all { (now, next) -> abs(next) < abs(now) })
    }

    /** It fades standing upright at full size, and nothing of it is left at the end. */
    @Test
    fun itIsUprightAndWholeBeforeItFadesAway() {
        val fading = life.filter { it.alpha < 1f && it.travel > 1f }
        assertTrue(fading.isNotEmpty())
        assertTrue(fading.all { abs(it.tilt) < 0.01f && abs(it.scale - 1f) < 0.001f })
        assertTrue(fading.zipWithNext().all { (now, next) -> next.alpha < now.alpha })
        assertEquals(0f, life.last().alpha, 0.001f)
    }
}
