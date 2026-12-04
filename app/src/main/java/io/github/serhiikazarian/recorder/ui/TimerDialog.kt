package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R

/** The whole dial's width where the screen allows it; only its top half shows. */
private val DialWidth = 412.dp

/** A navigation bar taller than this has buttons, not the gesture line: the dial then stands on top of it. */
private val GestureBarMax = 32.dp

/** How fast the hint over the dial changes. */
private const val HINT_SWAP_MS = 220

/**
 * A swipe up from the record button: how long to record, on half a rotary dial that stands on the bottom edge of
 * the screen. 1, 3, 5, 15, 30 or 55 minutes, or Other for any time up to 5 hours. Record starts it; it then stops
 * and saves by itself. A sheet, not an `AppDialog`: it sits at the bottom and follows the back swipe by itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimerDialog(onStart: (Long) -> Unit, onDismiss: () -> Unit, dial: TimerDialState = rememberTimerDial()) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Every drag belongs to the dial; the sheet closes by Cancel, a tap outside or back.
        sheetGesturesEnabled = false,
        // The panel draws itself, down to the very bottom edge, under the gesture line.
        containerColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        TimerPanel(dial, onStart, onDismiss)
    }
}

/** What the sheet shows: the title with Cancel and Record, a hint, and the half dial on the bottom edge. */
@Composable
internal fun TimerPanel(dial: TimerDialState, onStart: (Long) -> Unit, onDismiss: () -> Unit) {
    val screen = LocalConfiguration.current
    val width = minOf(DialWidth, screen.screenWidthDp.dp, screen.screenHeightDp.dp)
    val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val lift = if (bar > GestureBarMax) bar else 0.dp
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = lift), horizontalAlignment = Alignment.CenterHorizontally) {
            TimerHeader(dial.minutes, onStart, onDismiss)
            AnimatedContent(
                targetState = dial.free,
                transitionSpec = { fadeIn(tween(HINT_SWAP_MS)).togetherWith(fadeOut(tween(HINT_SWAP_MS))) },
                label = "hint",
            ) { free ->
                Text(
                    stringResource(if (free) R.string.timer_hint_other else R.string.timer_hint_presets),
                    Modifier.padding(horizontal = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
            TimerDial(dial, width, clear = bar - lift, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** The title, with Cancel and Record beside it: the dial has the bottom edge. */
@Composable
private fun TimerHeader(minutes: Int?, onStart: (Long) -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, top = 16.dp, end = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.timer_title),
            Modifier.weight(1f),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        NeutralButton(stringResource(R.string.action_cancel), onDismiss)
        TextButton(onClick = { minutes?.let { onStart(it * 60_000L) } }, enabled = minutes != null) {
            Text(stringResource(R.string.timer_start), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
