package io.github.serhiikazarian.recorder.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.EmptyEdges
import io.github.serhiikazarian.recorder.formatClock
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.first

/** How fast the time tag above the playback line fades in and out. */
private const val TAG_FADE_MS = 160

/** How fast the bars around the dot stir as a drag starts. */
private const val RIPPLE_RISE_MS = 180

/** How slowly the stirred bars calm down after a drag. */
private const val RIPPLE_FADE_MS = 420

/** The white handles' size; also how far the bar is inset at each end, so a handle never leaves it. */
internal val HandleRadius = 11.dp

/** The red playback dot's size. */
private val DotRadius = 7.dp

/** How thick the bar under the waveform is. */
private val TrackHeight = 6.dp

/** The line down from the playback dot: bolder than the handles' lines, so it reads at a glance. */
private val PlayheadWidth = 3.dp

/** The flag at the top of the playback line that shows its time, and the room kept for it. */
private val FlagHeight = 20.dp
private val FlagPadding = 7.dp
private val FlagSpace = FlagHeight + 4.dp

/** How long the waveform takes to grow in once it has been read. */
private const val REVEAL_MS = 900

/** The share of that time the sweep takes from the first bar to the last; each bar whips in ([EaseWhip]) in the rest. */
private const val REVEAL_SWEEP = 0.5f

/** How long the playback dot takes to fade in as playback opens, and out as it closes. */
private const val DOT_FADE_MS = 200

/** How far either side of a dragged dot the bars lift, and how far its red glow spreads. */
private val LiftReach = 16.dp
private val GlowReach = 8.dp

/** How red an empty end is: dim, so the waveform still reads through it. */
private const val EDGE_ALPHA = 0.18f

/** The red over an empty end reaches this far above the waveform and below it, and is this round. */
private val EdgeOverhang = 4.dp
private val EdgeCorner = 4.dp

/** How much the loudest bar right under a dragged dot grows. */
private const val RIPPLE_LIFT = 0.24f

/** How far the bars right beside a dragged dot turn towards its red. */
private const val GLOW_STRENGTH = 0.5f

/** The share of the red glow that depends on loudness; the rest depends only on nearness to the dot. */
private const val GLOW_LOUDNESS = 0.3f

/**
 * A waveform over a bar with a start and an end handle and, while [dot] is given, a red dot at
 * the playback position. Lines down from the handles and the dot show where they fall in the sound,
 * and while playback is paused, or the dot is dragged, a flag on the dot's line shows its time.
 * The waveform is bright between the handles and faint where it will be cut away. While the dot
 * is dragged, the bars beside it glow red, most vividly the nearest, and lift as much as they are loud.
 * A touch takes whichever of the three is nearest (see [gripAt]) and drags it; a dragged dot
 * is silent while held and seeks where it is let go. A handle let go past the dot brings it along: the dot glides back
 * onto that handle and playback moves there. Two fingers zoom in and move along (see [TrimZoom]). Empty ends, once
 * found, fade in dim red together and stay so until their handle snaps onto them: a handle dragged near its end snaps
 * onto it with a tick, and that end glows as its red goes (see [EdgeFlash]).
 */
@Composable
internal fun TrimBar(
    duration: Float,
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    /** Loudness slices, 0..1, spread evenly over the recording; null while not known. */
    peaks: FloatArray?,
    /** The same, [MAX_ZOOM] times finer, for a close look; null while not known. */
    finePeaks: FloatArray?,
    /** The playback position in ms; read while drawing, so its movement redraws only the bar. */
    dot: (() -> Float)?,
    /** Whether playback is running, so the dot glides along every frame. */
    playing: Boolean,
    /** The playback speed, 1 = normal: the dot glides at it. */
    speed: Float,
    /** Whether playback starts again at the start handle on reaching the end one. */
    looping: Boolean,
    /** Whether a flag on the dot's line shows its time; it also shows while the dot is dragged. */
    showTime: Boolean,
    onSeek: (Long) -> Unit,
    /** The dot is grabbed: playback goes quiet until [onSeek] on letting go. */
    onHold: () -> Unit,
    /** The recording's empty ends; null while not known, or when it has none. */
    edges: EmptyEdges?,
) {
    val look = trimBarLook()
    val drag = remember { DotDrag() }
    val dragging by remember { derivedStateOf { drag.at != null } }
    val playhead = rememberPlayhead(dot, playing, dragging || drag.returning.isRunning, range, speed, looping)
    val shownDot: (() -> Float)? = dot?.let { { playhead.at(it) } }
    // Both read only while drawing, like the dot, so they fade without recomposing anything.
    val flag by animateFloatAsState(if (showTime || dragging) 1f else 0f, tween(TAG_FADE_MS), label = "flag")
    val still = reduceMotion()
    val ripple by animateRipple(dragging, still = still)
    val presence by animatePresence(dot != null, still = still)
    val reveal = rememberReveal(peaks, still)
    val zoom = remember(duration) { TrimZoom(duration) }
    val detail = remember(peaks, finePeaks) { peaks?.let { WaveDetail(it, finePeaks) } }
    // Checked once, as the ends are found: an end its handle has already reached stays unmarked.
    val marked = remember(edges) { edges?.notReached(range, duration) }
    val edgeFlash = rememberEdgeFlash(marked, still)
    val edgeRed = remember(look.card) { EdgeRed(look.card.toArgb()) }
    val touch = rememberTouch(duration, zoom, range, shownDot, drag, still, marked, onRangeChange, onSeek, onHold) {
        edgeFlash.land(it)
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp + FlagSpace)
            .clipToBounds()
            // Full frame rate: left to itself, the phone may lower it for slow, faint motion like the red ends' fades,
            // which then stutter (Serj: "make this flashing smoother").
            .preferredFrameRate(FrameRateCategory.High)
            .pointerInput(duration, block = touch),
    ) {
        val bar = barLayout(duration, zoom.view)
        marked?.let { drawEdges(it, bar, edgeFlash, edgeRed) }
        detail?.let { drawWaveform(it.at(bar.zoom), bar, range, look, reveal.value, ripple, drag.rippleMs) }
        drawHandles(bar, range, look)
        if (presence > 0f) drawPlayhead(drag.shown(shownDot ?: { playhead.last }), bar, look, flag, presence)
    }
}

/**
 * Where to draw the playback dot. While playing it runs on its own clock (see [SeekGlide], as the card's seek bar
 * does), since the phone reads the position unevenly and wrongly for a moment after a start (Serj: "dot jutters,
 * jumps back a little sometimes"). Paused, it stays where it stopped while the player rests near it. Once playback
 * closes, it stays where it was last drawn, to fade out there.
 */
@Stable
private class Playhead {
    /** Where the dot glides, or stopped gliding; null shows the player's own position. */
    private var glided by mutableStateOf<Float?>(null)

    /** Where the dot was last drawn, in ms. */
    var last = 0f
        private set

    fun at(dot: () -> Float): Float = (glided ?: dot()).also { last = it }

    /** The dot is moved by hand: once let go it starts afresh from the player, which is already there. */
    fun letGo() {
        glided = null
    }

    /**
     * Glides the dot with the clock until cancelled, between the handles of [range] if it [loops]; [dot] is the
     * player's position, null once closed.
     */
    suspend fun glide(
        dot: () -> Float?,
        range: () -> ClosedFloatingPointRange<Float>,
        speed: () -> Float,
        loops: () -> Boolean,
    ) {
        val player = dot() ?: return
        val glide = SeekGlide(glided?.takeIf { near(it, player) } ?: player)
        while (true) {
            withFrameMillis { frame ->
                val (from, end) = range().let { it.start to it.endInclusive }
                dot()?.let { glided = glide.at(frame, it, end, speed(), loops(), from) }
            }
        }
    }

    /** Keeps the paused dot where it stopped until the player is elsewhere (a seek) or closed. */
    suspend fun rest(dot: () -> Float?) {
        val stopped = glided ?: return
        snapshotFlow { dot()?.let { near(stopped, it) } ?: false }.first { !it }
        glided = null
    }
}

/**
 * The playback dot's [Playhead]: gliding at [speed] while [playing] and not [touched], never past the end handle of
 * [range], where playback stops, or, [looping], turns back to the start handle.
 */
@Composable
private fun rememberPlayhead(
    dot: (() -> Float)?,
    playing: Boolean,
    touched: Boolean,
    range: ClosedFloatingPointRange<Float>,
    speed: Float,
    looping: Boolean,
): Playhead {
    val playhead = remember { Playhead() }
    val currentDot by rememberUpdatedState(dot)
    val currentRange by rememberUpdatedState(range)
    val currentSpeed by rememberUpdatedState(speed)
    val currentLooping by rememberUpdatedState(looping)
    LaunchedEffect(playing, touched) {
        when {
            touched -> playhead.letGo()
            playing -> playhead.glide({ currentDot?.invoke() }, { currentRange }, { currentSpeed }, { currentLooping })
            else -> playhead.rest { currentDot?.invoke() }
        }
    }
    return playhead
}

/** How strongly the bars around the dot are stirred: up quickly as a drag starts, fading slowly after. */
@Composable
private fun animateRipple(dragging: Boolean, still: Boolean): State<Float> = animateFloatAsState(
    if (dragging && !still) 1f else 0f,
    tween(if (dragging) RIPPLE_RISE_MS else RIPPLE_FADE_MS, easing = EaseOutSoft),
    label = "ripple",
)

/** How far the playback dot has faded in: in as playback opens, out as it closes; at once if [still]. */
@Composable
private fun animatePresence(present: Boolean, still: Boolean): State<Float> = animateFloatAsState(
    if (present) 1f else 0f,
    tween(if (still) 0 else DOT_FADE_MS),
    label = "dot",
)

/**
 * How far the waveform has grown in, 0..1, once [peaks] are known: each bar whips out of the centre line in turn,
 * sweeping left to right, rather than popping in when it is ready; with motion reduced ([still]) it is there at once.
 * Read only while drawing, so the animation redraws the bar and nothing else.
 */
@Composable
private fun rememberReveal(peaks: FloatArray?, still: Boolean): Animatable<Float, AnimationVector1D> {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(peaks) {
        if (peaks == null) return@LaunchedEffect
        if (still) reveal.snapTo(1f) else reveal.animateTo(1f, tween(REVEAL_MS, easing = EaseSteady))
    }
    return reveal
}

/** The trim bar's colours and its flag's text, from the theme. */
private class TrimBarLook(
    /** The dialog's own colour behind the bar, which the red ends are blended over. */
    val card: Color,
    val handle: Color,
    val track: Color,
    val dot: Color,
    val flagText: TextStyle,
    val measurer: TextMeasurer,
)

@Composable
private fun trimBarLook(): TrimBarLook {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    return TrimBarLook(
        card = colors.surfaceContainerHigh,
        handle = colors.onSurface,
        track = colors.surfaceContainerHighest,
        dot = colors.primary,
        flagText = SmallType.merge(Digits).copy(color = colors.onPrimary, fontWeight = FontWeight.SemiBold),
        measurer = measurer,
    )
}

/** Where things fall on the trim bar, in pixels. */
private class BarLayout(
    val inset: Float,
    val width: Float,
    val trackY: Float,
    val waveTop: Float,
    val waveHeight: Float,
    val duration: Float,
    /** The part of the recording in view: all of it, or less, zoomed in. */
    val view: TrimView,
) {
    val waveMiddle = waveTop + waveHeight / 2
    val zoom = view.zoom(duration)

    fun x(ms: Float) = inset + (ms - view.start) / view.span * width

    fun at(ms: Float) = Offset(x(ms), trackY)
}

private fun DrawScope.barLayout(duration: Float, view: TrimView): BarLayout {
    val inset = HandleRadius.toPx()
    val trackY = size.height - inset
    val waveTop = FlagSpace.toPx()
    return BarLayout(
        inset = inset,
        width = size.width - 2 * inset,
        trackY = trackY,
        waveTop = waveTop,
        waveHeight = trackY - waveTop - inset - 8.dp.toPx(),
        duration = duration,
        view = view,
    )
}

/**
 * The waveform, grown in as far as [shown] (0..1). Bright between the handles, faint where it will be
 * cut away, the change exactly at each handle's line, even through a bar, so it never trails a moving handle (Serj);
 * around [rippleMs], as strongly as [stir] (0..1), the bars glow red and lift.
 */
private fun DrawScope.drawWaveform(
    slices: FloatArray,
    bar: BarLayout,
    range: ClosedFloatingPointRange<Float>,
    look: TrimBarLook,
    shown: Float,
    stir: Float,
    rippleMs: Float,
) {
    val barWidth = bar.width * bar.zoom / slices.size * 0.6f
    val minBar = 2.dp.toPx()
    val rippleX = bar.x(rippleMs)
    val liftReach = LiftReach.toPx()
    val glowReach = GlowReach.toPx()

    // 1 right at the dragged dot, fading to about a third at [reach] either side.
    fun nearness(dx: Float, reach: Float): Float {
        val d = dx / reach
        return exp(-d * d) * stir
    }

    val tallest = bar.waveHeight / 2 + 5.dp.toPx()
    // Only the slices in view, and one beyond either side.
    val first = (bar.view.start / bar.duration * slices.size).toInt() - 1
    val last = ((bar.view.start + bar.view.span) / bar.duration * slices.size).toInt() + 1

    // Every bar, each the same shape in both passes; only the [kept] side's colour is drawn.
    fun bars(kept: Boolean) = (first.coerceAtLeast(0)..last.coerceAtMost(slices.lastIndex)).forEach { i ->
        val peak = slices[i]
        val due = ((shown - REVEAL_SWEEP * i / slices.size) / (1 - REVEAL_SWEEP)).coerceIn(0f, 1f)
        if (due == 0f) return@forEach
        val grow = EaseWhip.transform(due)
        val ms = (i + 0.5f) / slices.size * bar.duration
        // Around the dragged dot the nearest bars glow reddest, and loud bars lift where quiet ones
        // barely move. The cut-away part stays still.
        val stirred = stir > 0f && ms in range
        val dx = bar.x(ms) - rippleX
        val lift = if (stirred) RIPPLE_LIFT * nearness(dx, liftReach) * peak else 0f
        val half = min(max(peak * bar.waveHeight, minBar) / 2 * grow * (1 + lift), tallest)
        val base = look.handle.copy(alpha = (if (kept) 0.75f else 0.2f) * due)
        val loudness = 1 - GLOW_LOUDNESS + GLOW_LOUDNESS * peak
        val glow = if (stir > 0f && kept) GLOW_STRENGTH * nearness(dx, glowReach) * loudness else 0f
        val color = if (glow > 0f) lerp(base, look.dot, glow) else base
        val top = Offset(bar.x(ms), bar.waveMiddle - half)
        val bottom = Offset(bar.x(ms), bar.waveMiddle + half)
        drawLine(color, top, bottom, barWidth, StrokeCap.Round)
    }

    val from = bar.x(range.start)
    val to = bar.x(range.endInclusive)
    clipRect(left = from, right = to) { bars(kept = true) }
    clipRect(left = from, right = to, clipOp = ClipOp.Difference) { bars(kept = false) }
}

/**
 * The dim red over each empty end as seen over the [card], dithered ([ditheredOver]) so its fades have no steps. Each
 * step's tile is made once and shared by both ends, until Trim closes.
 */
private class EdgeRed(private val card: Int) {
    private val made = HashMap<Int, Brush>()

    fun at(alpha: Float): Brush = ditherStep(alpha).let { step -> made.getOrPut(step) { tile(step) } }

    private fun tile(step: Int): Brush {
        val pixels = ditheredOver(RecordRed.toArgb(), card, step)
        val tile = Bitmap.createBitmap(pixels, DITHER_SIDE, DITHER_SIDE, Bitmap.Config.ARGB_8888).asImageBitmap()
        return ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
    }
}

/** Each of the [edges], red as far as [flash] has it, behind the waveform. */
private fun DrawScope.drawEdges(edges: EmptyEdges, bar: BarLayout, flash: EdgeFlash, red: EdgeRed) {
    val top = bar.waveTop - EdgeOverhang.toPx()
    val height = bar.waveHeight + 2 * EdgeOverhang.toPx()

    fun end(grip: Grip, from: Float, to: Float) {
        val alpha = flash.at(grip) * EDGE_ALPHA
        if (alpha <= 0f) return
        val area = Size(bar.x(to) - bar.x(from), height)
        drawRoundRect(red.at(alpha), Offset(bar.x(from), top), area, CornerRadius(EdgeCorner.toPx()))
    }

    edges.edgeOf(Grip.Start, bar.duration)?.let { end(Grip.Start, 0f, it) }
    edges.edgeOf(Grip.End, bar.duration)?.let { end(Grip.End, it, bar.duration) }
}

/** The track, the kept part over it, and the two handles with their lines up through the waveform. */
private fun DrawScope.drawHandles(bar: BarLayout, range: ClosedFloatingPointRange<Float>, look: TrimBarLook) {
    val marker = 1.5.dp.toPx()
    fun mark(ms: Float) = drawLine(look.handle, Offset(bar.x(ms), bar.waveTop), bar.at(ms), marker)
    mark(range.start)
    mark(range.endInclusive)

    val stroke = TrackHeight.toPx()
    drawLine(look.track, bar.at(0f), bar.at(bar.duration), stroke, StrokeCap.Round)
    drawLine(look.handle, bar.at(range.start), bar.at(range.endInclusive), stroke, StrokeCap.Round)
    drawCircle(look.handle, HandleRadius.toPx(), bar.at(range.start))
    drawCircle(look.handle, HandleRadius.toPx(), bar.at(range.endInclusive))
}

/**
 * The playback dot at [ms] with its line, as far as [shown] (0..1) has faded in, and, as far as [flag]
 * (0..1) has too, the flag with its time.
 */
private fun DrawScope.drawPlayhead(ms: Float, bar: BarLayout, look: TrimBarLook, flag: Float, shown: Float) {
    val x = bar.x(ms)
    // Zoomed in, the dot may be out of view, and its flag with it.
    if (x < -DotRadius.toPx() || x > size.width + DotRadius.toPx()) return
    val dot = look.dot.copy(alpha = shown)
    drawLine(dot, Offset(x, bar.waveTop), bar.at(ms), PlayheadWidth.toPx(), StrokeCap.Round)
    drawCircle(dot, DotRadius.toPx(), bar.at(ms))
    val tag = flag * shown
    if (tag <= 0f) return
    // A rounded tag above the line, kept inside the bar at either end.
    val text = look.measurer.measure(formatClock(ms.toLong()), look.flagText)
    val height = FlagHeight.toPx()
    val padding = FlagPadding.toPx()
    val flagWidth = text.size.width + 2 * padding
    val left = (x - flagWidth / 2).coerceIn(0f, size.width - flagWidth)
    val color = look.dot.copy(alpha = tag)
    drawLine(color, Offset(x, height), Offset(x, bar.waveTop), PlayheadWidth.toPx())
    drawRoundRect(color, Offset(left, 0f), Size(flagWidth, height), CornerRadius(height / 2))
    drawText(text, topLeft = Offset(left + padding, (height - text.size.height) / 2), alpha = tag)
}
