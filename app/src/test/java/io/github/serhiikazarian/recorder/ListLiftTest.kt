package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.liftBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How far the list lifts as the finger pulls on past its end (2.97). */
class ListLiftTest {
    @Test
    fun itFollowsTheFirstPullByHalfThenEverLessAndNeverPastItsMost() {
        assertEquals(-10f, liftBy(0f, -20f, 150f), 0.001f)
        var lift = 0f
        var step = Float.MAX_VALUE
        repeat(200) {
            val next = liftBy(lift, -20f, 150f)
            assertTrue(lift - next <= step)
            step = lift - next
            lift = next
        }
        assertTrue(lift >= -150f && lift < -140f)
        // However hard the pull.
        assertEquals(-150f, liftBy(-100f, -10_000f, 150f), 0.001f)
    }
}
