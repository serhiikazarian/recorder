package io.github.serhiikazarian.recorder

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * How the live waveform is shaped. It is a pleasing approximation, not a meter: the phone hands over only each
 * moment's peak, and its own levelling pins ordinary close speech at the ceiling (1.94 drew that as a red wall).
 * So height here also grows with how long loud sound holds without a pause, and colour sits at the very top.
 */

/** How much deeper than measured a dip below the loudest bar nearby is drawn; the phone leaves only shallow ones. */
private const val DIP_DEPTH = 3f

/** How many bars each way count as nearby for that loudest bar (about half a second). */
private const val NEAR_BARS = 8

/** How steeply a bar grows with its level. */
private const val HEIGHT_CURVE = 1.5f

/** How much a bar leans on its neighbours: 0 not at all; 0.5 was too smooth (1.97), a lone tall bar a mere bump. */
private const val LEGATO = 0.25f

/** How far back the unbroken stretch of sound is weighed (about half a second at 0.88). */
private const val HOLD_PAST = 0.88f

/** How far ahead it is weighed; less than back, so a bar settles soon after it appears. */
private const val HOLD_AHEAD = 0.8f

/** The share of its height a loud bar gets at once; the rest comes as the sound holds without a pause. */
private const val SHORT_SHARE = 0.4f

/** How late that rest comes: higher keeps short sounds low for longer. */
private const val HOLD_CURVE = 2.5f

/** The height from which a bar's tips begin to warm: loud sound held for about a second and a half. */
private const val WARM_HEIGHT = 0.85f

/** The height at which a bar is red all through: loud sound held for about three seconds. */
private const val RED_HEIGHT = 0.98f

/** How closely the colour keeps to a bar's tips: higher leaves more of the bar its heart's colour. */
private const val TIP_CURVE = 2.5f

/** The heat at which a bar is red from tip to heart. */
const val FULL_HEAT = 4f

/**
 * The heights, 0..1, to draw for [levels] (each from [levelFromAmplitude], oldest first). Dips are deepened into
 * valleys, every bar leans on its neighbours, and a loud stretch grows taller the longer it holds, so the tallest
 * bar always stands among lower and lower ones. The last few heights still rise as later levels arrive.
 */
fun waveShape(levels: FloatArray): FloatArray {
    val last = levels.size - 1
    val own = FloatArray(levels.size)
    val hold = FloatArray(levels.size)
    for (i in levels.indices) {
        var near = 0f
        for (j in max(0, i - NEAR_BARS)..min(last, i + NEAR_BARS)) {
            near = max(near, levels[j])
        }
        val deepened = (near - DIP_DEPTH * (near - levels[i])).coerceIn(0f, 1f)
        own[i] = deepened.pow(HEIGHT_CURVE)
        hold[i] = if (near > 0f) (deepened / near).pow(HEIGHT_CURVE) else 0f
    }
    soften(own, LEGATO, LEGATO)
    soften(hold, HOLD_PAST, HOLD_AHEAD)
    return FloatArray(levels.size) { own[it] * (SHORT_SHARE + (1 - SHORT_SHARE) * hold[it].pow(HOLD_CURVE)) }
}

/** Blends each value with those before it ([past]) and after it ([ahead]), 0 not at all; beyond the ends is silence. */
private fun soften(values: FloatArray, past: Float, ahead: Float) {
    var run = 0f
    for (i in values.indices) {
        run = past * run + (1 - past) * values[i]
        values[i] = run
    }
    run = 0f
    for (i in values.indices.reversed()) {
        run = ahead * run + (1 - ahead) * values[i]
        values[i] = run
    }
}

/** How hot a bar of this [height] is: 0 plain, 1 yellow tips, 2 orange tips, 3 red tips, [FULL_HEAT] all red. */
fun heat(height: Float): Float = FULL_HEAT * ((height - WARM_HEIGHT) / (RED_HEIGHT - WARM_HEIGHT)).coerceIn(0f, 1f)

/**
 * The colour step at one point of a bar with this [heat]: 0 its own colour, 1 yellow, 2 orange, 3 and above red.
 * [fromHeart] runs from 0 at the middle to 1 at a tip. The tip has the bar's heat and the heart is one step cooler,
 * so a loud bar is yellow only at its tips, a louder one orange over a yellow heart, the loudest nearly all red.
 */
fun heatAt(heat: Float, fromHeart: Float): Float {
    val heart = max(0f, heat - 1f)
    return heart + (heat - heart) * fromHeart.pow(TIP_CURVE)
}
