package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.Waveforms
import io.github.serhiikazarian.recorder.formatClock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The shortest piece a recording can be trimmed down to. */
internal const val MIN_LENGTH_MS = 1_000f

/** How near a handle the paused playback dot counts as sitting on it, where its time tag stays hidden. */
private const val HANDLE_SLACK_MS = 100L

/** The longest the waveform may take to read before the window gives up on it. */
private const val PEAKS_TIMEOUT_MS = 4_000L

/** How fast the time tag above the playback line fades in and out. */
private const val TAG_FADE_MS = 160

/** How fast the bars around the dot stir as a drag starts. */
private const val RIPPLE_RISE_MS = 180

/** How slowly the stirred bars calm down after a drag. */
private const val RIPPLE_FADE_MS = 420

/** Keeps the handles where they were when the phone is turned. */
private val RangeSaver = Saver<ClosedFloatingPointRange<Float>, FloatArray>(
    save = { floatArrayOf(it.start, it.endInclusive) },
    restore = { it[0]..it[1] },
)

/**
 * Two handles cut off the start and the end of [recording]. The play button previews the
 * piece in between, using the app's own player, and stops at the end handle. While it is
 * open, a red dot shows the playback position and can be dragged to move it.
 */
@Composable
internal fun TrimDialog(recording: Recording, playback: PlaybackUi, actions: RecorderActions, onDismiss: () -> Unit) {
    val duration = recording.durationMs.toFloat().coerceAtLeast(MIN_LENGTH_MS)
    var range by rememberSaveable(stateSaver = RangeSaver) { mutableStateOf(0f..duration) }
    val startMs = range.start.toLong()
    val endMs = range.endInclusive.toLong()
    val opened = playback.id == recording.id
    val previewing = opened && playback.playing
    val changed = startMs > 0 || endMs < recording.durationMs
    // Paused somewhere between the handles. The position is read only while paused, so playing
    // never recomposes the window.
    val pausedInside = opened && !previewing && tagShownAt(playback.positionMs(), startMs, endMs)

    val peaks by rememberPeaks(recording)

    // The player itself pauses at the end handle, to the millisecond, and lets go when this closes.
    LaunchedEffect(opened, endMs) { if (opened) actions.stopAt(endMs) }
    DisposableEffect(Unit) { onDispose { actions.stopAt(null) } }

    fun preview() {
        if (previewing) {
            actions.togglePlay(recording) // pauses
            return
        }
        // From the dot if it sits inside the kept part, otherwise from the start handle.
        val from = playback.positionMs().takeIf { opened && it in startMs until endMs } ?: startMs
        actions.playFrom(recording, from)
    }

    val close = {
        if (opened) actions.closePlayer()
        onDismiss()
    }

    AppDialog(
        onDismissRequest = close,
        title = stringResource(R.string.action_trim),
        text = {
            TrimLayout(recording.name, startMs, endMs, previewing, ::preview) {
                TrimBar(
                    duration = duration,
                    range = range,
                    onRangeChange = { range = it },
                    peaks = peaks,
                    dot = if (opened) ({ playback.positionMs().toFloat() }) else null,
                    showTime = pausedInside,
                    onSeek = actions.seek,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    actions.trim(recording, startMs, endMs)
                    onDismiss()
                },
                enabled = changed,
            ) {
                Text(stringResource(R.string.action_save), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), close) },
    )
}

/**
 * The loudness slices of [recording], for its waveform. Usually prepared already (see
 * Waveforms.preload) and there at once; otherwise read when the window opens, and given up on if it
 * closes first. Null until then, and for good past [PEAKS_TIMEOUT_MS]: the bar then stands alone.
 */
@Composable
private fun rememberPeaks(recording: Recording): State<FloatArray?> {
    val context = LocalContext.current
    return produceState(Waveforms.inMemory(recording), recording) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(PEAKS_TIMEOUT_MS) { Waveforms.load(context, recording) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** The recording's [name] over the trim [bar], the handles' times under it, and the play button. */
@Composable
private fun TrimLayout(
    name: String,
    startMs: Long,
    endMs: Long,
    previewing: Boolean,
    onPreview: () -> Unit,
    bar: @Composable () -> Unit,
) {
    Column {
        Text(
            text = name,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        bar()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TimeLabel(startMs)
            TimeLabel(endMs)
        }
        Spacer(Modifier.height(12.dp))
        PreviewButton(previewing, onPreview, Modifier.align(Alignment.CenterHorizontally))
    }
}

/** Plays the kept part, or pauses it while [previewing]. */
@Composable
private fun PreviewButton(previewing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(52.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
    ) {
        Icon(
            painter = painterResource(if (previewing) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = stringResource(
                if (previewing) R.string.action_pause else R.string.action_play,
            ),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
        )
    }
}

/**
 * Whether the paused playback dot at [positionMs] shows its time: only between the handles, not on
 * either. At a handle the tag would only flash up as playback stops there or starts again from there.
 */
internal fun tagShownAt(positionMs: Long, startMs: Long, endMs: Long): Boolean =
    positionMs > startMs + HANDLE_SLACK_MS && positionMs < endMs - HANDLE_SLACK_MS

internal enum class Grip { Start, End, Dot }

/**
 * Which part of the trim bar a touch at [touchedMs] takes: the nearest of the two handles and
 * the playback [dotMs] (null when there is none). A handle wins a tie, so a dot parked on a
 * handle never stops that handle from being moved.
 */
internal fun gripAt(touchedMs: Float, range: ClosedFloatingPointRange<Float>, dotMs: Float?): Grip {
    val toStart = abs(touchedMs - range.start)
    val toEnd = abs(touchedMs - range.endInclusive)
    return when {
        dotMs != null && abs(touchedMs - dotMs) < min(toStart, toEnd) -> Grip.Dot
        toStart <= toEnd -> Grip.Start
        else -> Grip.End
    }
}

/** [range] with the [grip]ped handle moved to [ms], keeping at least [MIN_LENGTH_MS] between the two. */
internal fun moveHandle(
    grip: Grip,
    ms: Float,
    range: ClosedFloatingPointRange<Float>,
    duration: Float,
): ClosedFloatingPointRange<Float> = when (grip) {
    Grip.Start -> ms.coerceIn(0f, range.endInclusive - MIN_LENGTH_MS)..range.endInclusive
    Grip.End -> range.start..ms.coerceIn(range.start + MIN_LENGTH_MS, duration)
    Grip.Dot -> range
}

private val HandleRadius = 11.dp
private val DotRadius = 7.dp
private val TrackHeight = 6.dp

/** The line down from the playback dot: bolder than the handles' lines, so it reads at a glance. */
private val PlayheadWidth = 3.dp

/** The flag at the top of the playback line that shows its time, and the room kept for it. */
private val FlagHeight = 20.dp
private val FlagPadding = 7.dp
private val FlagSpace = FlagHeight + 4.dp

/** How long the waveform takes to grow in once it has been read. */
private const val REVEAL_MS = 520

/** The share of that time the sweep takes from the first bar to the last; each bar grows in the rest. */
private const val REVEAL_SWEEP = 0.45f

/** How close to the shortest length the handles count as closed in, for the tick (float rounding). */
private const val SNAP_SLACK_MS = 1f

/** How long the playback dot takes to glide back onto a handle that was moved past it. */
private const val RETURN_MS = 280

/** How far either side of a dragged dot the bars lift, and how far its red glow spreads. */
private val LiftReach = 16.dp
private val GlowReach = 8.dp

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
 * seeks where it is let go. A handle let go past the dot brings it along: the dot glides back
 * onto that handle and playback moves there.
 */
@Composable
private fun TrimBar(
    duration: Float,
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    /** Loudness slices, 0..1, spread evenly over the recording; null while not known. */
    peaks: FloatArray?,
    /** The playback position in ms; read while drawing, so its movement redraws only the bar. */
    dot: (() -> Float)?,
    /** Whether a flag on the dot's line shows its time; it also shows while the dot is dragged. */
    showTime: Boolean,
    onSeek: (Long) -> Unit,
) {
    val look = trimBarLook()
    var dragged by remember { mutableStateOf<Float?>(null) }
    val dragging by remember { derivedStateOf { dragged != null } }
    // Where the ripple was last centred, so it can fade out in place after the finger lets go.
    var rippleMs by remember { mutableFloatStateOf(0f) }
    // Both read only while drawing, like the dot, so they fade without recomposing anything.
    val flag by animateFloatAsState(if (showTime || dragging) 1f else 0f, tween(TAG_FADE_MS), label = "flag")
    val still = reduceMotion()
    val ripple by animateRipple(dragging, still)
    // The gesture below outlives recompositions, so it reads the latest of these.
    val currentRange by rememberUpdatedState(range)
    val currentDot by rememberUpdatedState(dot)
    val currentOnRangeChange by rememberUpdatedState(onRangeChange)
    val currentOnSeek by rememberUpdatedState(onSeek)

    // Shown in place of the dot while it glides back inside the handles; playback is already there.
    val returning = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val tick = rememberTick()

    val reveal = rememberReveal(peaks)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp + FlagSpace)
            .pointerInput(duration) {
                dragGrips(
                    duration = duration,
                    range = { currentRange },
                    dotMs = { currentDot?.invoke() },
                    onRangeChange = { currentOnRangeChange(it) },
                    onDotMove = {
                        dragged = it
                        rippleMs = it
                    },
                    onLetGo = { grip, kept ->
                        dragged?.let { currentOnSeek(it.toLong()) }
                        dragged = null
                        if (grip != Grip.Dot) {
                            scope.keepDotInside(currentDot?.invoke(), kept, returning, still, currentOnSeek, tick)
                        }
                    },
                    onSnap = tick,
                )
            },
    ) {
        val bar = barLayout(duration)
        peaks?.let { drawWaveform(it, bar, range, look, reveal.value, ripple, rippleMs) }
        drawHandles(bar, range, look)
        (dragged ?: dot?.let { if (returning.isRunning) returning.value else it() })?.let {
            drawPlayhead(it, bar, look, flag)
        }
    }
}

/** A light tick as something comes to rest against a limit; it follows the phone's touch feedback setting. */
@Composable
private fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
}

/** How strongly the bars around the dot are stirred: up quickly as a drag starts, fading slowly after. */
@Composable
private fun animateRipple(dragging: Boolean, still: Boolean): State<Float> = animateFloatAsState(
    if (dragging && !still) 1f else 0f,
    tween(if (dragging) RIPPLE_RISE_MS else RIPPLE_FADE_MS, easing = EaseOutSoft),
    label = "ripple",
)

/**
 * How far the waveform has grown in, 0..1, once [peaks] are known: it grows from the centre line,
 * sweeping left to right, rather than popping in when it is ready. Read only while drawing, so the
 * animation redraws the bar and nothing else.
 */
@Composable
private fun rememberReveal(peaks: FloatArray?): Animatable<Float, AnimationVector1D> {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(peaks) {
        if (peaks != null) reveal.animateTo(1f, tween(REVEAL_MS, easing = EaseOutSoft))
    }
    return reveal
}

/** The trim bar's colours and its flag's text, from the theme. */
private class TrimBarLook(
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
        handle = colors.onSurface,
        track = colors.surfaceContainerHighest,
        dot = colors.primary,
        flagText = TextStyle(
            color = colors.onPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
        ),
        measurer = measurer,
    )
}

/**
 * Lets a touch take whichever grip is nearest (see [gripAt]) and drag it. A handle reports each
 * move to [onRangeChange], the dot each place it is dragged to, inside the handles, to [onDotMove].
 * [onLetGo] learns which grip it was and where the handles ended up.
 */
private suspend fun PointerInputScope.dragGrips(
    duration: Float,
    range: () -> ClosedFloatingPointRange<Float>,
    dotMs: () -> Float?,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onDotMove: (Float) -> Unit,
    onLetGo: (Grip, ClosedFloatingPointRange<Float>) -> Unit,
    /** The handles have closed in to the shortest length, or the dot has reached a handle. */
    onSnap: () -> Unit,
) {
    val inset = HandleRadius.toPx()
    fun msAt(x: Float) = ((x - inset) / (size.width - 2 * inset) * duration).coerceIn(0f, duration)
    awaitEachGesture {
        val down = awaitFirstDown()
        val touched = msAt(down.position.x)
        val grip = gripAt(touched, range(), dotMs())
        // Kept here too, as the window may not have caught up with the last move yet.
        var latest = range()
        fun atLimit(dot: Float?) = if (grip == Grip.Dot) {
            dot != null && (dot <= latest.start || dot >= latest.endInclusive)
        } else {
            latest.endInclusive - latest.start <= MIN_LENGTH_MS + SNAP_SLACK_MS
        }

        // Ticks once on arriving at a limit, not again while it stays there, nor if it started there.
        var stopped = atLimit(dotMs())
        fun moveTo(ms: Float) {
            var at: Float? = null
            if (grip == Grip.Dot) {
                at = ms.coerceIn(latest.start, latest.endInclusive)
                onDotMove(at)
            } else {
                latest = moveHandle(grip, ms, latest, duration)
                onRangeChange(latest)
            }
            val stops = atLimit(at)
            if (stops && !stopped) onSnap()
            stopped = stops
        }
        moveTo(touched)
        down.consume()
        drag(down.id) {
            moveTo(msAt(it.position.x))
            it.consume()
        }
        onLetGo(grip, latest)
    }
}

/**
 * Moves playback onto the nearer handle if a handle was let go past the dot at [at], and lets the
 * dot glide there in [returning]. Started at once, so no frame shows the dot already in its new place.
 */
private fun CoroutineScope.keepDotInside(
    at: Float?,
    kept: ClosedFloatingPointRange<Float>,
    returning: Animatable<Float, AnimationVector1D>,
    still: Boolean,
    onSeek: (Long) -> Unit,
    onLanded: () -> Unit,
) {
    if (at == null) return
    val inside = at.coerceIn(kept.start, kept.endInclusive)
    if (inside == at) return
    onSeek(inside.toLong())
    if (still) {
        onLanded()
        return
    }
    launch(start = CoroutineStart.UNDISPATCHED) {
        returning.snapTo(at)
        returning.animateTo(inside, tween(RETURN_MS, easing = EaseOutSoft))
        onLanded()
    }
}

/** Where things fall on the trim bar, in pixels. */
private class BarLayout(
    val inset: Float,
    val width: Float,
    val trackY: Float,
    val waveTop: Float,
    val waveHeight: Float,
    val duration: Float,
) {
    val waveMiddle = waveTop + waveHeight / 2

    fun x(ms: Float) = inset + ms / duration * width

    fun at(ms: Float) = Offset(x(ms), trackY)
}

private fun DrawScope.barLayout(duration: Float): BarLayout {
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
    )
}

/**
 * The waveform, grown in as far as [shown] (0..1). Bright between the handles, faint where it will be
 * cut away; around [rippleMs], as strongly as [stir] (0..1), the bars glow red and lift.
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
    val barWidth = bar.width / slices.size * 0.6f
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
    slices.forEachIndexed { i, peak ->
        val grow = ((shown - REVEAL_SWEEP * i / slices.size) / (1 - REVEAL_SWEEP)).coerceIn(0f, 1f)
        if (grow == 0f) return@forEachIndexed
        val ms = (i + 0.5f) / slices.size * bar.duration
        // Around the dragged dot the nearest bars glow reddest, and loud bars lift where quiet ones
        // barely move. The cut-away part stays still.
        val stirred = stir > 0f && ms in range
        val dx = bar.x(ms) - rippleX
        val lift = if (stirred) RIPPLE_LIFT * nearness(dx, liftReach) * peak else 0f
        val half = min(max(peak * bar.waveHeight, minBar) / 2 * grow * (1 + lift), tallest)
        val base = look.handle.copy(alpha = (if (ms in range) 0.75f else 0.2f) * grow)
        val loudness = 1 - GLOW_LOUDNESS + GLOW_LOUDNESS * peak
        val glow = if (stirred) GLOW_STRENGTH * nearness(dx, glowReach) * loudness else 0f
        val color = if (glow > 0f) lerp(base, look.dot, glow) else base
        val top = Offset(bar.x(ms), bar.waveMiddle - half)
        val bottom = Offset(bar.x(ms), bar.waveMiddle + half)
        drawLine(color, top, bottom, barWidth, StrokeCap.Round)
    }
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

/** The playback dot at [ms] with its line and, as far as [flag] (0..1) has faded in, the flag with its time. */
private fun DrawScope.drawPlayhead(ms: Float, bar: BarLayout, look: TrimBarLook, flag: Float) {
    val x = bar.x(ms)
    drawLine(look.dot, Offset(x, bar.waveTop), bar.at(ms), PlayheadWidth.toPx(), StrokeCap.Round)
    drawCircle(look.dot, DotRadius.toPx(), bar.at(ms))
    if (flag <= 0f) return
    // A rounded tag above the line, kept inside the bar at either end.
    val text = look.measurer.measure(formatClock(ms.toLong()), look.flagText)
    val height = FlagHeight.toPx()
    val padding = FlagPadding.toPx()
    val flagWidth = text.size.width + 2 * padding
    val left = (x - flagWidth / 2).coerceIn(0f, size.width - flagWidth)
    val color = look.dot.copy(alpha = flag)
    drawLine(color, Offset(x, height), Offset(x, bar.waveTop), PlayheadWidth.toPx())
    drawRoundRect(color, Offset(left, 0f), Size(flagWidth, height), CornerRadius(height / 2))
    drawText(text, topLeft = Offset(left + padding, (height - text.size.height) / 2), alpha = flag)
}
