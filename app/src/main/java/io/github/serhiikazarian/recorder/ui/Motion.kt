package io.github.serhiikazarian.recorder.ui

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/** A soft deceleration used for things settling into place. */
val EaseOutSoft = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Speeding up as it goes, like something falling, for the moment just before it lands. */
val EaseInFall = CubicBezierEasing(0.4f, 0f, 1f, 1f)

/**
 * A short push and a long easing off, like a list let go by a thumb. At its fastest it moves only about twice
 * its average pace ([EaseOutSoft]: four times), so a long slide has the fewest rows to build in any one frame.
 */
val EaseSlide = CubicBezierEasing(0.3f, 0f, 0.3f, 1f)

/** Lands just past its mark and settles back: a slight bounce, as each countdown number arrives. */
val EaseLand = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** A gentle in-and-out for looping, breathing motion. */
val EaseInOutSoft = CubicBezierEasing(0.45f, 0f, 0.55f, 1f)

/** Gentler still, a sine's rise and fall: slow, faint fades that must not seem to lurch through their middle. */
val EaseBreath = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)

/**
 * Like a whip: shoots past its mark, about a fifth, flicks back a little under it and settles, for things that snap
 * into being (Serj: "Elastic whip animation"). A spring's swing, damped to rest exactly at 1.
 */
val EaseWhip = Easing { t -> 1 - exp(-WHIP_DAMPING * t) * cos(WHIP_SWINGS * PI.toFloat() * t) * (1 - t) }

/**
 * How far one of a row of things has whipped in ([EaseWhip]) as [shown] runs 0 to 1: each starts in turn by [at], its
 * place in the row from 0 to 1, the last starting [sweep] of the way through.
 */
fun whipIn(shown: Float, at: Float, sweep: Float): Float =
    EaseWhip.transform(((shown - sweep * at) / (1 - sweep)).coerceIn(0f, 1f))

/** How quickly [EaseWhip]'s swing dies down... */
private const val WHIP_DAMPING = 4f

/** ...and how many half swings it makes. */
private const val WHIP_SWINGS = 3f

/** An even pace, for motion that keeps time with something steady, like new levels arriving. */
val EaseSteady: Easing = LinearEasing

/**
 * True when the phone asks for less motion ("Remove animations" in accessibility,
 * or the animator scale set to off in developer options). Looping animations are then
 * left out entirely; one-shot transitions are already shortened by the system.
 */
@Composable
fun reduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (e: RuntimeException) {
            false
        }
    }
}

/** The record red with a little depth: lighter at the top, deeper at the bottom. */
fun glossyRed(height: Float): Brush = Brush.verticalGradient(
    0f to RecordRedLight,
    0.55f to RecordRed,
    1f to RecordRedDeep,
    startY = 0f,
    endY = height,
)

/** A faint highlight near the top edge, like light falling on a rounded surface. */
fun sheen(width: Float, height: Float, strength: Float = 0.26f): Brush = Brush.radialGradient(
    0f to Color.White.copy(alpha = strength),
    1f to Color.Transparent,
    center = Offset(width / 2f, height * 0.08f),
    radius = maxOf(width, height) * 0.62f,
)
