package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.DITHER_SIDE
import io.github.serhiikazarian.recorder.ui.ditherStep
import io.github.serhiikazarian.recorder.ui.ditheredAlphas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trim's red ends fade through the levels between the screen's own ([ditheredAlphas]). */
class DitherTest {
    private val pixels = DITHER_SIDE * DITHER_SIDE

    @Test
    fun theTileIsItsAlphaOnAverage() {
        for (alpha in listOf(0f, 0.001f, 0.09f, 0.18f, 0.27f, 0.5f, 1f)) {
            val tile = ditheredAlphas(ditherStep(alpha))
            assertEquals(pixels, tile.size)
            assertEquals(alpha * 255, tile.average().toFloat(), 0.5f / pixels)
            assertTrue(tile.all { it in 0..255 })
        }
    }

    /** Every step up lights one more pixel, so the fade never stands still nor jumps a whole level at once. */
    @Test
    fun eachStepLightsOneMorePixel() {
        for (step in 0 until ditherStep(1f)) {
            val now = ditheredAlphas(step)
            val next = ditheredAlphas(step + 1)
            assertEquals(1, next.indices.count { next[it] == now[it] + 1 })
            assertEquals(pixels - 1, next.indices.count { next[it] == now[it] })
        }
    }

    /** Between two levels the lit pixels spread over the tile, never bunched in a row, so no pattern shows. */
    @Test
    fun halfwayIsACheckerboard() {
        val tile = ditheredAlphas(10 * pixels + pixels / 2)
        for (y in 0 until DITHER_SIDE) {
            for (x in 0 until DITHER_SIDE) {
                assertEquals(if ((x + y) % 2 == 0) 11 else 10, tile[y * DITHER_SIDE + x])
            }
        }
    }
}
