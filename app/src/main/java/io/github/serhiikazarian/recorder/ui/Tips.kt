package io.github.serhiikazarian.recorder.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.RecorderApp
import io.github.serhiikazarian.recorder.RoundTrips
import io.github.serhiikazarian.recorder.Sounds
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The tips, one to a page, in the order they are swiped through. */
private val TIPS = listOf(
    R.string.tip_countdown,
    R.string.tip_timer,
    R.string.tip_bookmark,
)

/** How much of the screen's width the card takes, leaving a strip at each side as other dialogs do. */
private const val CARD_WIDTH = 0.92f

/** The room inside the card round the bulb, the tip and the dots. */
private val CardPadding = 20.dp

/** The bulb's size, and the gap between it and the tip. */
private val BulbSize = 24.dp
private val BulbGap = 16.dp

/** A page dot's size, and the gap between dots. */
private val DotSize = 6.dp
private val DotGap = 8.dp

/** How faint the dots of the other pages are (1 = as bright as the current one). */
private const val DOT_DIM_ALPHA = 0.35f

/** The mark in a tip's text that stands for the red button (an emoji would not survive the resources whole). */
private const val RECORD_MARK = "●"
private const val RECORD_DOT = "recordDot"

/** The red dot's size, as a share of the text's size. */
private const val RECORD_DOT_EM = 0.9f

/** The tip's least lines, so a short tip leaves the card as tall as a longer one and the dots stay put. */
private const val TIP_LINES = 2

/** The hidden turn: how long the bulb turns into a waveform and back, and how long it stays one. */
private const val WAVE_TURN_MS = 400
private const val WAVE_HOLD_MS = 2_000L

/** The waveform's bars, the time each takes to breathe in and out, and how low a bar sinks (1 = full height). */
private const val WAVE_BARS = 5
private const val WAVE_BREATH_MS = 700
private const val WAVE_LOW = 0.3f

/** The gap between the chord's notes, each lighting its dot, and how long the dots stay lit after the last. */
private const val NOTE_GAP_MS = 220L
private const val CHORD_HOLD_MS = 900L

/**
 * ⋮ > Tips: a small card with a bulb, one tip and the page dots; a swipe goes to the next tip. A tap outside the card
 * or Back closes it.
 */
@Composable
internal fun TipsCard(onDismiss: () -> Unit) {
    val back = remember { BackPreview(leaves = true) }
    val pages = rememberPagerState { TIPS.size }
    val turn = rememberHiddenTurn(pages)
    // Sized by the card, as the other dialogs are, so a tap beside it falls outside it and closes it.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Composed inside the dialog's own window, where its back gestures arrive.
        back.Follow(onBack = onDismiss)
        Surface(
            modifier = back.modifier.fillMaxWidth(CARD_WIDTH),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(vertical = CardPadding)) {
                HorizontalPager(pages, verticalAlignment = Alignment.Top) { page -> Tip(TIPS[page], turn.wave.value) }
                PageDots(pages, turn.lit, Modifier.align(Alignment.CenterHorizontally).padding(top = CardPadding))
            }
        }
    }
}

@Composable
private fun Tip(text: Int, wave: Float) {
    Box(Modifier.fillMaxWidth().padding(horizontal = CardPadding), contentAlignment = Alignment.CenterStart) {
        // Every tip is laid out unseen, so each page is as tall as the longest tip and the card keeps one size as it
        // is swiped, whatever the phone's font size; the tip shown sits halfway down that height (Serj).
        Box(Modifier.padding(start = BulbSize + BulbGap)) {
            TIPS.forEach { tip -> TipText(tip, Modifier.alpha(0f).clearAndSetSemantics {}, minLines = TIP_LINES) }
        }
        // The bulb halfway down the tip too, however many lines it takes (Serj).
        Row(verticalAlignment = Alignment.CenterVertically) {
            Bulb(wave)
            TipText(text, Modifier.padding(start = BulbGap))
        }
    }
}

@Composable
private fun TipText(text: Int, modifier: Modifier, minLines: Int = 1) = Text(
    text = withRecordDots(stringResource(text)),
    inlineContent = RecordDotContent,
    style = BodyType,
    color = MaterialTheme.colorScheme.onSurface,
    minLines = minLines,
    modifier = modifier,
)

/** The tip with each ● drawn as the record button's red disc, the same on every phone. */
private fun withRecordDots(text: String) = buildAnnotatedString {
    text.split(RECORD_MARK).forEachIndexed { i, part ->
        if (i > 0) appendInlineContent(RECORD_DOT, RECORD_MARK)
        append(part)
    }
}

private val RecordDotContent = mapOf(
    RECORD_DOT to InlineTextContent(
        Placeholder(RECORD_DOT_EM.em, RECORD_DOT_EM.em, PlaceholderVerticalAlign.TextCenter),
    ) { Box(Modifier.fillMaxSize().background(RecordRed, CircleShape)) },
)

/** The bulb, or as it turns ([wave] 0 to 1) a small waveform breathing in its place. */
@Composable
private fun Bulb(wave: Float) {
    Box(Modifier.size(BulbSize)) {
        Icon(
            painterResource(R.drawable.ic_bulb),
            contentDescription = null,
            tint = BookmarkYellow,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = 1 - wave
                scaleX = 1 - wave / 2
                scaleY = 1 - wave / 2
            },
        )
        // Composed only while the turn lasts, so nothing loops once it is over.
        if (wave > 0f) Waveform(Modifier.fillMaxSize().alpha(wave))
    }
}

@Composable
private fun Waveform(modifier: Modifier) {
    val breath by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = 2 * PI.toFloat(),
        animationSpec = infiniteRepeatable(tween(WAVE_BREATH_MS, easing = EaseSteady)),
        label = "breath",
    )
    Canvas(modifier) {
        val step = size.width / (2 * WAVE_BARS - 1)
        repeat(WAVE_BARS) { bar ->
            val swing = (1 + sin(breath + bar * PI.toFloat() / 2)) / 2
            val half = (size.height - step) / 2 * (WAVE_LOW + (1 - WAVE_LOW) * swing)
            val x = step * (2 * bar + 0.5f)
            drawLine(BookmarkYellow, Offset(x, center.y - half), Offset(x, center.y + half), step, StrokeCap.Round)
        }
    }
}

/** Tips' hidden turn (Serj): the bulb breathes as a waveform while the dots play a soft chord, one note each. */
@Stable
private class HiddenTurn(private val sounds: Sounds?, private val still: Boolean) {
    val wave = Animatable(0f)

    /** How many dots the chord has lit, 0 when it is not playing. */
    var lit by mutableIntStateOf(0)
        private set

    suspend fun play(dots: Int) = coroutineScope {
        if (!still) {
            launch {
                wave.animateTo(1f, tween(WAVE_TURN_MS, easing = EaseOutSoft))
                delay(WAVE_HOLD_MS)
                wave.animateTo(0f, tween(WAVE_TURN_MS, easing = EaseOutSoft))
            }
        }
        repeat(dots) { dot ->
            lit = dot + 1
            sounds?.note(dot)
            delay(NOTE_GAP_MS)
        }
        delay(CHORD_HOLD_MS)
        lit = 0
    }
}

/** Watches the pages for three quick round trips (RoundTrips) and plays the turn on the third. */
@Composable
private fun rememberHiddenTurn(pages: PagerState): HiddenTurn {
    val app = LocalContext.current.applicationContext as? RecorderApp
    val still = reduceMotion()
    val turn = remember { HiddenTurn(app?.sounds, still) }
    LaunchedEffect(pages) {
        val trips = RoundTrips(last = pages.pageCount - 1)
        snapshotFlow { pages.currentPage }.collect { page ->
            if (trips.landed(page, SystemClock.uptimeMillis())) launch { turn.play(pages.pageCount) }
        }
    }
    return turn
}

/** A dot for each tip, the current one bright, or those the hidden chord has [lit]. */
@Composable
private fun PageDots(pages: PagerState, lit: Int, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(DotGap)) {
        repeat(pages.pageCount) { page ->
            val bright = if (lit > 0) page < lit else page == pages.currentPage
            val alpha = if (bright) 1f else DOT_DIM_ALPHA
            Box(Modifier.size(DotSize).background(color.copy(alpha = alpha), CircleShape))
        }
    }
}
