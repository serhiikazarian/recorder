package io.github.serhiikazarian.recorder.ui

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

/** How close the bar zooms in by itself as a handle snaps onto its empty end (Serj: "zoom in accordingly")... */
private const val NEAR_ZOOM = 4f

/** ...and how long it takes to get there. */
private const val NEAR_MS = 320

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
        val narrowest = min(duration, max(duration / MAX_ZOOM, MIN_SPAN_MS))
        val newSpan = (span / factor).coerceIn(narrowest, duration)
        val share = (focusMs - start) / span
        return TrimView((focusMs - share * newSpan - panMs).coerceIn(0f, duration - newSpan), newSpan)
    }

    /** Whether, let go here, the bar snaps back to the whole recording. */
    fun snapsBack(duration: Float) = zoom(duration) < SNAP_ZOOM

    /** [t] (0..1) of the way to [other]. */
    fun toward(other: TrimView, t: Float) = TrimView(start + (other.start - start) * t, span + (other.span - span) * t)
}

internal fun wholeView(duration: Float) = TrimView(0f, duration)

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
 * A handle snapped onto its empty end zooms it in by itself ([closeIn]), and back out as the handle is let go.
 */
@Stable
internal class TrimZoom(private val duration: Float) {
    var view by mutableStateOf(wholeView(duration))
        private set
    private var snapping: Job? = null

    /** Whether the bar zoomed in by itself, to go back out once the handle is let go. */
    private var closedIn = false

    fun pinch(focusMs: Float, factor: Float, panMs: Float) {
        snapping?.cancel()
        closedIn = false
        view = view.pinched(focusMs, factor, panMs, duration)
    }

    /** The fingers have lifted: nearly all out, it snaps back, with [onSnap]; at once if [still]. */
    fun settle(scope: CoroutineScope, still: Boolean, onSnap: () -> Unit) {
        val whole = wholeView(duration)
        if (view == whole || !view.snapsBack(duration)) return
        onSnap()
        glide(scope, whole, still, SNAP_MS)
    }

    /**
     * A handle has snapped onto its empty end at [handleMs]: the bar glides [NEAR_ZOOM] times in about it, so it stays
     * where it is; not when already that close.
     */
    fun closeIn(scope: CoroutineScope, handleMs: Float, still: Boolean) {
        val zoom = view.zoom(duration)
        if (closedIn || zoom >= NEAR_ZOOM) return
        closedIn = true
        glide(scope, view.pinched(handleMs, NEAR_ZOOM / zoom, 0f, duration), still, NEAR_MS)
    }

    /** The handle is let go: if the bar zoomed in by itself, it glides back out to the whole recording. */
    fun backOut(scope: CoroutineScope, still: Boolean) {
        if (!closedIn) return
        closedIn = false
        glide(scope, wholeView(duration), still, NEAR_MS)
    }

    /** Glides the view to [to] in [ms]; at once if [still]. */
    private fun glide(scope: CoroutineScope, to: TrimView, still: Boolean, ms: Int) {
        snapping?.cancel()
        if (still) {
            view = to
            return
        }
        val from = view
        snapping = scope.launch {
            animate(0f, 1f, animationSpec = tween(ms, easing = EaseOutSoft)) { t, _ -> view = from.toward(to, t) }
        }
    }
}
