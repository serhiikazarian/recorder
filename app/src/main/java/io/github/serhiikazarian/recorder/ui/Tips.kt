package io.github.serhiikazarian.recorder.ui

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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

/**
 * ⋮ > Tips: a small card with a bulb, one tip and the page dots; a swipe goes to the next tip. A tap outside the card
 * or Back closes it.
 */
@Composable
internal fun TipsCard(onDismiss: () -> Unit) {
    val back = remember { BackPreview(leaves = true) }
    val pages = rememberPagerState { TIPS.size }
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
                HorizontalPager(pages, verticalAlignment = Alignment.Top) { page -> Tip(TIPS[page]) }
                PageDots(pages, Modifier.align(Alignment.CenterHorizontally).padding(top = CardPadding))
            }
        }
    }
}

@Composable
private fun Tip(text: Int) {
    Box(Modifier.fillMaxWidth().padding(horizontal = CardPadding), contentAlignment = Alignment.CenterStart) {
        // Every tip is laid out unseen, so each page is as tall as the longest tip and the card keeps one size as it
        // is swiped, whatever the phone's font size; the tip shown sits halfway down that height (Serj).
        Box(Modifier.padding(start = BulbSize + BulbGap)) {
            TIPS.forEach { tip -> TipText(tip, Modifier.alpha(0f).clearAndSetSemantics {}, minLines = TIP_LINES) }
        }
        // The bulb halfway down the tip too, however many lines it takes (Serj).
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_bulb),
                contentDescription = null,
                tint = BookmarkYellow,
                modifier = Modifier.size(BulbSize),
            )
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

/** A dot for each tip, the current one bright. */
@Composable
private fun PageDots(pages: PagerState, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(DotGap)) {
        repeat(pages.pageCount) { page ->
            val alpha = if (page == pages.currentPage) 1f else DOT_DIM_ALPHA
            Box(Modifier.size(DotSize).background(color.copy(alpha = alpha), CircleShape))
        }
    }
}
