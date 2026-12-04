package io.github.serhiikazarian.recorder

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * How the live waveform is shaped. A bar's height is its level, as it always was. Its colour is not: the phone hands
 * over only each moment's peak, and its own levelling pins ordinary close speech at the ceiling (1.94 drew that as a
 * red wall). So colour is an approximation of loudness: it comes only where loud sound holds without a pause.
 */

/** How much a bar's height leans on its neighbours: 0 is the plain level, 0.25 was still too smooth (1.98). */
private const val LEGATO = 0.1f

/** How much deeper than measured a dip below the loudest bar nearby counts as a pause; the phone's are shallow. */
private const val DIP_DEPTH = 3f

/** How many bars each way count as nearby for that loudest bar (about half a second). */
private const val NEAR_BARS = 8

/** How steeply loudness grows with the level. */
private const val LOUD_CURVE = 1.5f

/** How far back the unbroken stretch of sound is weighed (about half a second at 0.88). */
private const val HOLD_PAST = 0.88f

/** How far ahead it is weighed; less than back, so a bar's colour settles soon after it appears. */
private const val HOLD_AHEAD = 0.8f

/** The share of its loudness a loud bar has at once; the rest comes as the sound holds without a pause. */
private const val SHORT_SHARE = 0.4f

/** How late that rest comes: higher keeps short sounds plain for longer. */
private const val HOLD_CURVE = 2.5f

/** The held loudness from which a bar's tips begin to warm: loud sound held for about a second and a half. */
private const val WARM_HOLD = 0.85f

/** The held loudness at which a bar is red all through: loud sound held for about three seconds. */
private const val RED_HOLD = 0.98f

/** How closely the colour keeps to a bar's tips: higher leaves more of the bar its heart's colour. */
private const val TIP_CURVE = 2.5f

/** The heat at which a bar is red from tip to heart. */
const val FULL_HEAT = 4f

/**
 * What to draw for each level, oldest first: a bar's height, 0..1, and how hot its colour is, 0 plain, 1 yellow
 * tips, 2 orange tips, 3 red tips, [FULL_HEAT] all red ([heatAt]).
 */
class WaveShape(val heights: FloatArray, val heats: FloatArray)

/**
 * The shape of [levels] (each from [levelFromAmplitude], oldest first). Heights are the level squared, so a quiet
 * room stays calm and speech stands out, leaning only lightly on the neighbours. The last few values still change
 * a little as later levels arrive.
 */
fun waveShape(levels: FloatArray): WaveShape {
    val heights = FloatArray(levels.size) { levels[it] * levels[it] }
    soften(heights, LEGATO, LEGATO)
    return WaveShape(heights, heats(levels))
}

/**
 * How hot each bar is: the loudest level near it, times how unbroken the sound around it is. Both change gently
 * from bar to bar, so a single quieter bar among hot ones only cools the colour around it and never stands plain
 * between them (2.00 judged each bar by its own level too, and left white ones between red). Ordinary talk, with
 * its pauses, stays plain; the colour climbs only while loud sound holds, and falls away to both sides.
 */
private fun heats(levels: FloatArray): FloatArray {
    val last = levels.size - 1
    val loud = FloatArray(levels.size)
    val hold = FloatArray(levels.size)
    for (i in levels.indices) {
        var near = 0f
        for (j in max(0, i - NEAR_BARS)..min(last, i + NEAR_BARS)) {
            near = max(near, levels[j])
        }
        val deepened = (near - DIP_DEPTH * (near - levels[i])).coerceIn(0f, 1f)
        loud[i] = near.pow(LOUD_CURVE)
        hold[i] = if (near > 0f) (deepened / near).pow(LOUD_CURVE) else 0f
    }
    soften(hold, HOLD_PAST, HOLD_AHEAD)
    return FloatArray(levels.size) {
        val held = loud[it] * (SHORT_SHARE + (1 - SHORT_SHARE) * hold[it].pow(HOLD_CURVE))
        FULL_HEAT * ((held - WARM_HOLD) / (RED_HOLD - WARM_HOLD)).coerceIn(0f, 1f)
    }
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

/**
 * The colour step at one point of a bar with this [heat]: 0 its own colour, 1 yellow, 2 orange, 3 and above red.
 * [fromHeart] runs from 0 at the middle to 1 at a tip. The tip has the bar's heat and the heart is one step cooler,
 * so a loud bar is yellow only at its tips, a louder one orange over a yellow heart, the loudest nearly all red.
 */
fun heatAt(heat: Float, fromHeart: Float): Float {
    val heart = max(0f, heat - 1f)
    return heart + (heat - heart) * fromHeart.pow(TIP_CURVE)
}
