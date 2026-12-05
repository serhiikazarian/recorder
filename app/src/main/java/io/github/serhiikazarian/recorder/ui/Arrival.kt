package io.github.serhiikazarian.recorder.ui

import android.content.ContentUris
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.RecState
import io.github.serhiikazarian.recorder.Recording
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/*
 * A just-saved recording, or a copy just begun, drops into the top of the list: it falls from under the
 * top day label, bounces twice and rocks a little as it lands, while the label's cover hides it until it
 * comes out from under the label. The cover belongs to the still label, never to the moving card. A list
 * scrolled away from its top glides back there first, so the drop is seen.
 */

/** How long a just-saved recording waits, so the list has faded in before it drops into place. */
private const val ARRIVE_DELAY_MS = 120L

/** How far above its place a just-saved recording starts its drop: no higher than its day label's cover. */
private val ArriveDrop = 34.dp

/** How long a just-saved recording takes to fall into its place. */
private const val ARRIVE_FALL_MS = 300

/** How long its first, bigger bounce lasts, up and back down. */
private const val ARRIVE_BOUNCE_MS = 220

/** How long its second bounce lasts: quicker than the first, so the rhythm is uneven like a real drop. */
private const val ARRIVE_REBOUND_MS = 110

/** How high the first bounce goes, as a share of the drop (0.2 of 34 dp is about 7 dp). */
private const val ARRIVE_BOUNCE_HEIGHT = 0.2f

/** How high the second bounce goes, as a share of the drop. */
private const val ARRIVE_REBOUND_HEIGHT = 0.05f

/** How far it tilts while falling, in degrees; each bounce rocks it the other way, a little less. */
private const val ARRIVE_TILT_DEG = 2f

/** How far it rocks back at the first touchdown, as a share of [ARRIVE_TILT_DEG]. */
private const val ARRIVE_ROCK_FIRST = 0.6f

/** How far it rocks the other way at the second touchdown, as a share of [ARRIVE_TILT_DEG]. */
private const val ARRIVE_ROCK_SECOND = 0.3f

/** How far down it is fully opaque, as a share of the drop, so the bounces never dim it. */
private const val ARRIVE_OPAQUE_AT = 0.35f

/**
 * How far down its drop a card comes, slowly, while its take is still being saved; the rest it falls, lands
 * and bounces as any card does, once the take is saved.
 */
private const val SAVING_REACH = 0.7f

/** How long the card takes to glide to each further hundredth of that slow way down. */
private const val SINK_STEP_MS = 250

/** How far the day label's cover reaches into the new card's place, so its fade is long and soft. */
private val CoverReach = 28.dp

/** How fast the day label's cover fades away at the end of the drop. */
private const val COVER_OUT_MS = 260

/**
 * How thick the cover's fade is, from the bottom of the day label (0) to where it ends (1):
 * solid at the top, clear at the bottom, on a smooth S-curve so there is no visible edge at either end.
 */
private val CoverFade = listOf(
    0f to 1f,
    0.2f to 0.9f,
    0.4f to 0.65f,
    0.6f to 0.35f,
    0.8f to 0.1f,
    1f to 0f,
)

/**
 * The recording just saved or copied, which drops into the list once; null when there is none. [saving] tells
 * how far one that is still being written out has got, 0 to 1, and null once it is saved (or for any other
 * recording). [ahead]: the recordings listed before their files are saved, a copy or a long take.
 */
@Stable
internal class Arrival(val saving: (Long) -> Float? = { null }, val ahead: () -> Set<Long> = { emptySet() }) {
    var id by mutableStateOf<Long?>(null)

    /** Set while the list glides up to show the arrival ([ShowArrival]): its card falls once the list is still. */
    var gliding by mutableStateOf(false)

    /** How strongly the top day label covers the card dropping under it: 1 while it drops, 0 otherwise. */
    var cover by mutableFloatStateOf(0f)

    /** Lifts the cover as the second, small bounce begins, not after it. */
    suspend fun liftCover() {
        delay((ARRIVE_FALL_MS + ARRIVE_BOUNCE_MS).toLong())
        animate(1f, 0f, animationSpec = tween(COVER_OUT_MS, easing = EaseInOutSoft)) { value, _ -> cover = value }
    }
}

/**
 * Follows the recording being written; once it stops, it is the one to drop into the list. So is a recording
 * newly listed [ahead] of its file, a copy. [saving]: how far the writing out has got (see [Arrival]).
 */
@Composable
internal fun rememberArrival(active: RecState.Active?, saving: (Long) -> Float?, ahead: () -> Set<Long>): Arrival {
    val currentSaving by rememberUpdatedState(saving)
    val currentAhead by rememberUpdatedState(ahead)
    val arrival = remember { Arrival({ currentSaving(it) }, { currentAhead() }) }
    val writing = active?.uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
    var last by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(writing) {
        if (writing == null) arrival.id = last else last = writing
    }
    LaunchedEffect(arrival) {
        // The newest of them: ids only grow.
        snapshotFlow { arrival.ahead().maxOrNull() }.filterNotNull().collect { arrival.id = it }
    }
    return arrival
}

/**
 * When a recording arrives in the [list] while its top is out of view, the list glides up there, so the drop is
 * seen; the card waits meanwhile ([Arrival.gliding]). A finger on the list stops the glide.
 */
@Composable
internal fun ShowArrival(arrival: Arrival, list: List<Recording>, title: TitleSpace) {
    // Only once it is listed: a discarded take never comes.
    val coming = remember(arrival.id, list) { arrival.id?.takeIf { id -> list.any { it.id == id } } }
    val still = reduceMotion()
    LaunchedEffect(coming) {
        if (coming == null) return@LaunchedEffect
        arrival.gliding = true
        try {
            title.showTop(glide = !still)
        } finally {
            arrival.gliding = false
        }
    }
}

/** A card's drop into the list: how far it has come (0 to 1, dipping under 1 as it bounces), and its tilt. */
internal class DropIn(arriving: Boolean) {
    val progress = Animatable(if (arriving) 0f else 1f)
    val tilt = Animatable(if (arriving) -ARRIVE_TILT_DEG else 0f)

    /** Set when it starts to fall; until then its row takes no room, so the rows under it stay put. */
    private var started = !arriving

    /** Set once it first reaches its place; from then on its row keeps its full height through the bounces. */
    private var landed = !arriving

    /** Simply there, for less motion. */
    suspend fun settle() {
        progress.snapTo(1f)
        tilt.snapTo(0f)
        started = true
        landed = true
    }

    /**
     * Falls faster and faster under the [arrival]'s cover, lands, bounces twice and rocks. A long take or a big
     * copy that is still being written comes down slowly first, for as long as that lasts, so the wait is part
     * of the drop.
     */
    suspend fun fall(id: Long, arrival: Arrival) {
        progress.snapTo(0f)
        tilt.snapTo(-ARRIVE_TILT_DEG)
        started = false
        landed = false
        delay(ARRIVE_DELAY_MS)
        // A list gliding up to show it has to come to rest first.
        snapshotFlow { arrival.gliding }.first { !it }
        // The card is still invisible here, so the cover can appear at once.
        arrival.cover = 1f
        started = true
        sink { arrival.saving(id) }
        coroutineScope {
            launch { progress.animateTo(1f, fallAndBounce(from = progress.value)) }
            launch { tilt.animateTo(0f, rock()) }
            launch { arrival.liftCover() }
        }
    }

    /**
     * While the take is still being written out ([saved] gives how far, null once it is done), the card comes
     * down as far as the writing has got, to [SAVING_REACH] of its drop at most, gliding from each step to the
     * next. Returns at once for a take that is saved already.
     */
    private suspend fun sink(saved: () -> Float?) {
        snapshotFlow(saved).takeWhile { it != null }.collectLatest { done ->
            progress.animateTo(sunk(done ?: 0f), tween(SINK_STEP_MS, easing = LinearEasing))
        }
    }

    /** The row's height for a card [cardHeight] tall, read while laying it out, each frame of the drop. */
    fun rowHeight(cardHeight: Int, dropPx: Float): Int {
        val p = progress.value
        if (p >= 1f) landed = true
        return dropRowHeight(cardHeight, p, dropPx, started, landed)
    }
}

/**
 * How tall a dropping card's row is: nothing until it starts to fall, then only the part of the card
 * below its place's top, at [progress] of a [dropPx] fall, so the card pushes the rows under it down
 * instead of leaving an empty space for it; its full height once [landed], through the bounces.
 */
internal fun dropRowHeight(cardHeight: Int, progress: Float, dropPx: Float, started: Boolean, landed: Boolean): Int =
    when {
        !started -> 0
        landed -> cardHeight
        else -> (cardHeight - (1f - progress) * dropPx).roundToInt().coerceAtLeast(0)
    }

/**
 * Drops the just-saved recording into place once; every other card stays put. A card first shown while it is
 * listed ahead of its file, a copy, drops in too: it comes down as the copying goes.
 */
@Composable
internal fun rememberDropIn(id: Long, arrival: Arrival): DropIn {
    // Looked at once, unwatched: who else is listed ahead is no business of this card's.
    val listedAhead = remember { Snapshot.withoutReadObservation { id in arrival.ahead() } }
    val arriving = id == arrival.id || listedAhead
    val drop = remember { DropIn(arriving) }
    val still = reduceMotion()
    LaunchedEffect(arriving) {
        if (!arriving) return@LaunchedEffect
        try {
            if (still) drop.settle() else drop.fall(id, arrival)
        } finally {
            arrival.cover = 0f
            // Another card's arrival is not this one's to end: its drop would stop half-way.
            if (arrival.id == id) arrival.id = null
        }
    }
    return drop
}

/** How far down its drop, 0 to 1, a card has sunk whose take is [done] written out, 0 to 1. */
internal fun sunk(done: Float): Float = done.coerceIn(0f, 1f) * SAVING_REACH

/** Falls faster and faster from [from] of the way down, lands, then bounces up twice, lower and quicker. */
private fun fallAndBounce(from: Float) = keyframes {
    val landed = ARRIVE_FALL_MS
    val bounced = landed + ARRIVE_BOUNCE_MS
    durationMillis = bounced + ARRIVE_REBOUND_MS
    from at 0 using EaseInFall
    1f at landed using EaseOutSoft
    1f - ARRIVE_BOUNCE_HEIGHT at landed + ARRIVE_BOUNCE_MS / 2 using EaseInFall
    1f at bounced using EaseOutSoft
    1f - ARRIVE_REBOUND_HEIGHT at bounced + ARRIVE_REBOUND_MS / 2 using EaseInFall
}

/** Tilted while falling, then rocking the other way at each touchdown, a little less each time. */
private fun rock() = keyframes {
    val landed = ARRIVE_FALL_MS
    durationMillis = landed + ARRIVE_BOUNCE_MS + ARRIVE_REBOUND_MS
    -ARRIVE_TILT_DEG at 0 using EaseInOutSoft
    ARRIVE_TILT_DEG * ARRIVE_ROCK_FIRST at landed using EaseInOutSoft
    -ARRIVE_TILT_DEG * ARRIVE_ROCK_SECOND at landed + ARRIVE_BOUNCE_MS using EaseInOutSoft
}

/**
 * Draws the card where its [drop] has reached: above its place, tilted, fading in on the way down.
 * It passes behind the day label's cover above it, which hides it until it comes out from under it.
 */
internal fun Modifier.dropIn(drop: DropIn): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, drop.rowHeight(placeable.height, ArriveDrop.toPx())) { placeable.place(0, 0) }
}.graphicsLayer {
    val p = drop.progress.value
    translationY = -(1f - p) * ArriveDrop.toPx()
    rotationZ = drop.tilt.value
    alpha = (p / ARRIVE_OPAQUE_AT).coerceIn(0f, 1f)
}

/**
 * While a new card drops in under this day label, a cover of the [background]: solid from the row
 * [gap] above the label down to its bottom, so the card is hidden while it is up there, then a long
 * soft fade that reaches into the card's place. [strength] is 0 the rest of the time, so a still list
 * shows nothing, and it fades to 0 after the card lands, so the fade lifts gently instead of switching off.
 */
internal fun Modifier.arrivalCover(background: Color, gap: Dp, strength: () -> Float): Modifier = drawBehind {
    val a = strength()
    if (a <= 0f) return@drawBehind
    val top = -(gap.toPx() - 1f) // Stops one pixel short of the row above, so it is never touched.
    val bottom = size.height + (gap + CoverReach).toPx()
    val solidUntil = (size.height - top) / (bottom - top)
    val stops = CoverFade.map { (at, thickness) ->
        solidUntil + at * (1f - solidUntil) to background.copy(alpha = thickness * a)
    }
    drawRect(
        brush = Brush.verticalGradient(*stops.toTypedArray(), startY = top, endY = bottom),
        topLeft = Offset(0f, top),
        size = Size(size.width, bottom - top),
    )
}
