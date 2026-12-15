package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.ditherStep
import io.github.serhiikazarian.recorder.ui.ditheredOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trim's red ends fade through the levels between the screen's own, in the colour seen ([ditheredOver]). */
class DitherTest {
    private val red = 0xFFE5483A.toInt()
    private val card = 0xFF232326.toInt()

    private fun channel(tile: IntArray, shift: Int) = tile.map { it shr shift and 0xFF }

    /** Each channel's tile average, in levels. */
    private fun seen(step: Int, shift: Int) = channel(ditheredOver(red, card, step), shift).average()

    @Test
    fun theTileIsTheBlendOnAverageAndOpaque() {
        for (alpha in listOf(0f, 0.01f, 0.09f, 0.18f, 0.27f, 1f)) {
            val tile = ditheredOver(red, card, ditherStep(alpha))
            assertTrue(tile.all { it ushr 24 == 0xFF })
            for (shift in intArrayOf(16, 8, 0)) {
                val over = card shr shift and 0xFF
                val blend = over + ((red shr shift and 0xFF) - over) * alpha
                assertEquals(blend.toDouble(), channel(tile, shift).average(), 1.0 / 16 + 0.01)
            }
        }
    }

    /**
     * Serj: "instead of going 0,10,20,30". From clear to the dim red, green, which the eye weighs most, moves only
     * about six levels; seen through the tile it never jumps more than a sixteenth of one from step to step.
     */
    @Test
    fun theFadeNeverJumpsAWholeLevel() {
        for (shift in intArrayOf(16, 8, 0)) {
            for (step in 0 until ditherStep(0.27f)) {
                val jump = seen(step + 1, shift) - seen(step, shift)
                assertTrue("step $step, shift $shift: $jump", jump >= 0 && jump <= 1.0 / 16 + 1e-9)
            }
        }
    }

    @Test
    fun clearIsTheCardItself() {
        assertTrue(ditheredOver(red, card, 0).all { it == card })
    }
}
