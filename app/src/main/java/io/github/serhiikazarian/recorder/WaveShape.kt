package io.github.serhiikazarian.recorder

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * How the live waveform is shaped, from the phone's reading to a bar's height and colour. The phone hands over only
 * each moment's peak, and its own levelling pins ordinary close speech near the ceiling (1.94 drew that as a red
 * wall). So heights keep room at the top, where loud speech lives ([barHeight]), and colour is an approximation of
 * loudness: it comes only where loud sound holds without a pause.
 */

/** How much a bar's height leans on its neighbours each way, 0 not at all: a trace, so dips between syllables show. */
private const val SMOOTHING = 0.05f

/** How tall soft sound stands at least, as a share of the full bar (Serj: "react more to quiter sounds"). */
private const val QUIET_REACH = 0.45f

/** How fast that least height falls away towards silence: above 1, so a quiet room stays calm. */
private const val QUIET_CURVE = 1.4f

/** How deep the ripple cuts into a full bar, 0 not at all (Serj: "you can be a little sneaky with visualisation"). */
private const val RIPPLE_DEPTH = 0.45f

/** The ripple's quick swell, in radians per bar: about a syllable long. */
private const val RIPPLE_FAST = 1.7

/** Its slow swell, about a word long, out of step with the quick one so the pattern never visibly repeats. */
private const val RIPPLE_SLOW = 0.61

/** How much deeper than measured a dip below the loudest bar nearby counts as a pause; the phone's are shallow. */
private const val DIP_DEPTH = 3f

/** How many bars each way count as nearby for that loudest bar (about half a second). */
private const val NEAR_BARS = 8

/** At most this many bars are echoed into a take's unheard past ([echoPast]), about 7 s: more than a strip shows. */
private const val ECHO_BARS = 120

/**
 * How many of the first levels heard the echo is made of, about 0.7 s. There is no echo until they have come, and
 * after it never changes: built from fewer, it reshuffled with each new level and read as the strip catching up (Serj).
 */
private const val ECHO_SOURCE = 12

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
 * How the phone's peak readings become levels and bars: [floorDb] below full scale and lower is silence, [gainDb]
 * lifts the reading first, and [heightCurve] is how steeply a bar grows near the top ([barHeight]): higher leaves
 * loud passages more shape and quiet ones lower (2.51). Music mode records without the phone's automatic volume,
 * 20-30 dB quieter, so it reaches deeper (2.48), is lifted (2.51) and grows on a gentler curve, so quiet and middle
 * sound stands half as tall again or more (2.55, Serj: "make it react stronger at least up to 50%"). Speech, levelled
 * by the phone near the ceiling, grows steeply, so its few decibels of syllables and dips read as peaks and valleys
 * (Serj: "should have more peaks and valleys, instead of looking squashed").
 */
enum class LevelScale(val floorDb: Float, val gainDb: Float, val heightCurve: Float) {
    SPEECH(-48f, 0f, 8f),
    MUSIC(-72f, 8f, 1.2f),
}

/** A 16-bit peak [amplitude] as a level, 0..1, in even decibel steps on [scale]. */
fun levelOf(amplitude: Int, scale: LevelScale): Float {
    if (amplitude <= 0) return 0f
    val db = 20f * log10(amplitude / 32767f) + scale.gainDb
    return ((db - scale.floorDb) / -scale.floorDb).coerceIn(0f, 1f)
}

/**
 * A bar's height, 0..1, for a [level] on [scale]: even steps of the level grow the bar by even ratios, so near the
 * top each decibel still shows and only a full-scale peak reaches the full height. Below about -6 dB a bar never
 * drops under [QUIET_REACH] times its level to the [QUIET_CURVE], so soft sound still moves while a quiet room stays
 * low; loud speech above that, and Music mode, which already stands taller, keep their curve.
 */
fun barHeight(level: Float, scale: LevelScale = LevelScale.SPEECH): Float = max(
    (exp(scale.heightCurve * level) - 1) / (exp(scale.heightCurve) - 1),
    QUIET_REACH * level.pow(QUIET_CURVE),
)

/**
 * What to draw for each level, oldest first: a bar's height, 0..1, and how hot its colour is, 0 plain, 1 yellow,
 * 2 orange tips, 3 red tips, both over a yellow heart, [FULL_HEAT] all red ([heatAt]).
 */
class WaveShape(val heights: FloatArray, val heats: FloatArray)

/**
 * The shape of [levels] (each from [levelOf] on [scale], oldest first). Each height is its level's ([barHeight])
 * leaning a touch on its neighbours, so a word rises and falls as one; the room [barHeight] keeps at the top stays,
 * so loud talk is never a wall. The last few bars still change a little as later levels arrive.
 */
fun waveShape(levels: FloatArray, scale: LevelScale = LevelScale.SPEECH): WaveShape {
    val heights = FloatArray(levels.size) { barHeight(levels[it], scale) }
    soften(heights, SMOOTHING, SMOOTHING)
    return WaveShape(heights, heats(levels))
}

/**
 * [levels] (oldest first) with the take's past before them filled in, up to [recorded] levels in all. The app opened
 * midway through a take (from the pill, say) heard nothing of what came before, and dots there read as silence. So
 * the first levels heard ([ECHO_SOURCE]) are mirrored back from the oldest one, over and over: the strip runs on as
 * the sound did, and an echoed bar keeps its level, gliding left with the rest (Serj: "You can create an illusion if
 * necessary"). Until those levels have come, nothing is echoed.
 */
fun echoPast(levels: FloatArray, recorded: Long): FloatArray {
    val known = levels.size
    val missing = (minOf(recorded, ECHO_BARS.toLong()) - known).toInt()
    if (known < ECHO_SOURCE || missing <= 0) return levels
    val source = ECHO_SOURCE
    return FloatArray(missing + known) { i ->
        if (i >= missing) return@FloatArray levels[i - missing]
        // How far back from the oldest level heard, 0 the nearest; there and back through the source.
        val back = (missing - 1 - i) % (2 * source)
        levels[if (back < source) back else 2 * source - 1 - back]
    }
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
 * [fromHeart] runs from 0 at the middle to 1 at a tip. Up to yellow a bar is one colour all through; hotter, the
 * tip has the bar's heat over a heart one step cooler but never under yellow, so a bar is never white inside
 * (Serj, 2.51: "Leave gradient intact just щоби не біле всередині").
 */
fun heatAt(heat: Float, fromHeart: Float): Float {
    val heart = max(min(heat, 1f), heat - 1f)
    return heart + (heat - heart) * fromHeart.pow(TIP_CURVE)
}

/**
 * How much of a bar at [height] (0..1) to draw, for the [count]th level of the take: the phone pins close talk at the
 * ceiling, so whole words would stand as a wall of full bars. This invented ripple gives loud bars a living outline
 * and leaves quiet ones almost as measured. A count always gets the same ripple, so a bar keeps its height as it
 * glides.
 */
fun ripple(height: Float, count: Long): Float {
    val wave = (1 + 0.6 * sin(RIPPLE_FAST * count) + 0.4 * sin(RIPPLE_SLOW * count)) / 2
    return 1f - RIPPLE_DEPTH * wave.toFloat() * height
}
