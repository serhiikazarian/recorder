package io.github.serhiikazarian.recorder.ui

import kotlin.math.roundToInt

/*
 * A dim colour faded by alpha alone moves through only a few of the screen's 256 levels: Trim's dim red over the dark
 * card spans about ten, and each showed as a step (Serj: "Flashing has to have no visible steps"). A tile whose pixels
 * are some a level above the rest is the fraction between two levels on average, too fine to see. Pure, so tests run it.
 */

/** A 4×4 ordered dither: the order in which the tile's pixels take the next level. */
private val DITHER_ORDER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

/** The tile's side, in pixels. */
internal const val DITHER_SIDE = 4

/** [alpha] (0..1) in the tile's steps: 256 levels, each split in as many as the tile has pixels. */
internal fun ditherStep(alpha: Float): Int = (alpha.coerceIn(0f, 1f) * 255 * DITHER_ORDER.size).roundToInt()

/** Each of the tile's pixels' alpha, 0..255, row by row: [step] ([ditherStep]) on average. */
internal fun ditheredAlphas(step: Int): IntArray {
    val level = step / DITHER_ORDER.size
    val lit = step % DITHER_ORDER.size
    return IntArray(DITHER_ORDER.size) { level + if (DITHER_ORDER[it] < lit) 1 else 0 }
}
