package io.github.serhiikazarian.recorder.ui

import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * A dim colour faded over the card moves through only a few of the screen's 256 levels: Trim's dim red over the dark
 * card passes about six in green, which the eye weighs most, and each showed as a step (Serj: "Why it can't go
 * gradually from 0 transparency to whatever it has to, instead of going 0,10,20,30"). So the colour seen is worked out
 * here, and a tile of it has some pixels a level above the rest in every channel: the fraction between two levels on
 * average, too fine to see. Fading the red's transparency instead (5.15) left the seen colour stepping. Pure, so tests
 * run it.
 */

/** A 4×4 ordered dither: the order in which the tile's pixels take the next level. */
private val DITHER_ORDER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

/** The tile's side, in pixels. */
internal const val DITHER_SIDE = 4

/** [alpha] (0..1) in steps of a sixteenth of a level, the tile's finest: one tile for each. */
internal fun ditherStep(alpha: Float): Int = (alpha.coerceIn(0f, 1f) * 255 * DITHER_ORDER.size).roundToInt()

/**
 * The tile's pixels, opaque, row by row: [color] over [card] (both 0xAARRGGBB, the card opaque) as far as [step]
 * ([ditherStep]) has it, each channel on average exactly that blend.
 */
internal fun ditheredOver(color: Int, card: Int, step: Int): IntArray {
    val alpha = step / (255.0 * DITHER_ORDER.size)
    return IntArray(DITHER_ORDER.size) { pixel ->
        // Above the share of the tile still to take the next level, this pixel takes it.
        val threshold = (DITHER_ORDER[pixel] + 0.5) / DITHER_ORDER.size
        var argb = 0xFF shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            val over = card shr shift and 0xFF
            val seen = over + ((color shr shift and 0xFF) - over) * alpha
            val level = floor(seen).toInt() + if (seen - floor(seen) > threshold) 1 else 0
            argb = argb or (level.coerceIn(0, 255) shl shift)
        }
        argb
    }
}
