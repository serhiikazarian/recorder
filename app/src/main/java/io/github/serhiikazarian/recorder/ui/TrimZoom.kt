package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The most the trim bar zooms in, and how many times finer its close-up waveform is read. */
internal const val MAX_ZOOM = 8

/** The least the zoomed bar shows: seconds, never milliseconds (Serj: "not our goal to be like nuclear timer"). */
private const val MIN_SPAN_MS = 2_000f

/** Let go zoomed in less than this, the bar snaps back to the whole recording. */
private const val SNAP_ZOOM = 1.25f

/** How long the snap back to the whole recording takes. */
private const val SNAP_MS = 240

/** How long the bar takes to zoom in by itself once a handle is let go on its empty end ([TrimZoom.frame]). */
private const val FRAME_MS = 400

/** How long it takes to zoom back out from a handle pushed against its side ([TrimZoom.widen]): a little slower. */
private const val WIDEN_MS = 650

/** The part of the recording the trim bar shows, from [start], [span] long, in ms. */
internal data class TrimView(val start: Float, val span: Float) {
    /** How many times closer than the whole of a recording [duration] long. */
    fun zoom(duration: Float) = duration / span

    /** The time at [share] (0..1) of the way across. */
    fun msAt(share: Float, duration: Float) = (start + share * span).coerceIn(0f, duration)

    /**
     * Pinched by [factor] about [focusMs], which stays under the fingers, and moved by [panMs]; never closer than
     * [MAX_ZOOM] times or [MIN_SPAN_MS], never wider than the recording or past either end.
     */
    fun pinched(focusMs: Float, factor: Float, panMs: Float, duration: Float): TrimView {
        val newSpan = (span / factor).coerceIn(narrowest(duration), duration)
        val share = (focusMs - start) / span
        return TrimView((focusMs - share * newSpan - panMs).coerceIn(0f, duration - newSpan), newSpan)
    }

    /** Whether, let go here, the bar snaps back to the whole recording. */
    fun snapsBack(duration: Float) = zoom(duration) < SNAP_ZOOM

    /** Opened out to the recording's start, or [toStart] false its end, the other side kept: one side's zoom undone. */
    fun widened(toStart: Boolean, duration: Float) =
        if (toStart) framedView(0f, start + span, duration) else framedView(start, duration, duration)

    /** [t] (0..1) of the way to [other]. */
    fun toward(other: TrimView, t: Float) = TrimView(start + (other.start - start) * t, span + (other.span - span) * t)
}

internal fun wholeView(duration: Float) = TrimView(0f, duration)

/** The least of a recording [duration] long the bar shows: [MAX_ZOOM] times in, never under [MIN_SPAN_MS]. */
private fun narrowest(duration: Float) = min(duration, max(duration / MAX_ZOOM, MIN_SPAN_MS))

/** From [fromMs] to [toMs] of a recording [duration] long, never closer than [narrowest] nor past either end. */
internal fun framedView(fromMs: Float, toMs: Float, duration: Float): TrimView {
    val span = max(toMs - fromMs, narrowest(duration))
    return TrimView(fromMs.coerceIn(0f, duration - span), span)
}

/**
 * The waveform at each zoom: [coarse] until twice in, then [fine] ([MAX_ZOOM] times as many slices) merged so
 * that the bars stay about as wide as they are over the whole recording, and the detail grows as it zooms in.
 */
internal class WaveDetail(private val coarse: FloatArray, fine: FloatArray?) {
    // For 2×, 4×, 8×: every 4, 2, 1 fine slices as one.
    private val steps = if (fine == null) {
        emptyList()
    } else {
        generateSequence(2) { it * 2 }.takeWhile { it <= MAX_ZOOM }.map { merged(fine, MAX_ZOOM / it) }.toList()
    }

    fun at(zoom: Float): FloatArray {
        val step = log2(zoom).toInt().coerceAtMost(steps.size)
        return if (step < 1) coarse else steps[step - 1]
    }
}

/** [slices] taken [by] at a time, each group as loud as its loudest. */
internal fun merged(slices: FloatArray, by: Int) = FloatArray(slices.size / by) { i ->
    (0 until by).maxOf { slices[i * by + it] }
}

/**
 * The trim bar's zoom: two fingers pinch and move it; let go nearly all out, it snaps back to the whole recording.
 * A handle let go on its empty end zooms it in by itself onto what is left to trim ([frame]), and it stays so; one
 * pushed against the bar's side zooms it back out on that side ([widen]).
 */
@Stable
internal class TrimZoom(private val duration: Float) {
    var view by mutableStateOf(wholeView(duration))
        private set
    private var gliding: Job? = null

    fun pinch(focusMs: Float, factor: Float, panMs: Float) {
        gliding?.cancel()
        view = view.pinched(focusMs, factor, panMs, duration)
    }

    /** The fingers have lifted: nearly all out, it snaps back, with [onSnap]; at once if [still]. */
    fun settle(scope: CoroutineScope, still: Boolean, onSnap: () -> Unit) {
        val whole = wholeView(duration)
        if (view == whole || !view.snapsBack(duration)) return
        onSnap()
        glide(scope, whole, still, SNAP_MS)
    }

    /** A handle has been let go on its empty end: the bar glides to [to] ([EmptyEdges.framed]) and stays so. */
    fun frame(scope: CoroutineScope, to: TrimView, still: Boolean) = glide(scope, to, still, FRAME_MS)

    /**
     * A handle has been pushed against the bar's side: the bar eases out to that end of the recording, [toStart] or
     * not, as [frame] glided in (Serj: "same as zoom in work"), with [onStep] after each step so the handle keeps to
     * the finger.
     */
    fun widen(scope: CoroutineScope, toStart: Boolean, still: Boolean, onStep: () -> Unit) {
        val to = view.widened(toStart, duration)
        if (to == view || gliding?.isActive == true) return
        glide(scope, to, still, WIDEN_MS, EaseSlide, onStep)
    }

    /** Glides the view to [to] in [ms], with [onStep] after each step; at once if [still]. */
    private fun glide(
        scope: CoroutineScope,
        to: TrimView,
        still: Boolean,
        ms: Int,
        easing: Easing = EaseInOutSoft,
        onStep: () -> Unit = {},
    ) {
        gliding?.cancel()
        if (still) {
            view = to
            onStep()
            return
        }
        val from = view
        gliding = scope.launch {
            animate(0f, 1f, animationSpec = tween(ms, easing = easing)) { t, _ ->
                view = from.toward(to, t)
                onStep()
            }
            view = to
            onStep()
        }
    }
}
