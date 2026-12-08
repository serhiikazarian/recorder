package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R

/** The whole dial's width where the screen allows it; only its top half shows. */
private val DialWidth = 412.dp

/** A navigation bar taller than this has buttons, not the gesture line: the dial then stands on top of it. */
private val GestureBarMax = 32.dp

/** How fast the hint over the dial changes. */
private const val HINT_SWAP_MS = 220

/** The Record pill's fill in dark mode: strong record red under a white word. */
private const val PILL_TINT_DARK = 0.55f

/** The Record pill's fill in light mode: a breath of record red under a deep red word. */
private const val PILL_TINT_LIGHT = 0.16f

/** How far the Record pill swells under a finger: a tiny spring, the record button's own ([rememberPressSwell]). */
private const val PILL_SWELL = 1.06f

/** How faint Record is while there is no time to record yet. */
private const val PILL_OFF_ALPHA = 0.38f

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
        // Every drag belongs to the dial; the sheet closes by a tap outside or back.
        sheetGesturesEnabled = false,
        // The panel draws itself, down to the very bottom edge, under the gesture line.
        containerColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        TimerPanel(dial, onStart)
    }
}

/** What the sheet shows: Record, a hint, and the half dial on the bottom edge. */
@Composable
internal fun TimerPanel(dial: TimerDialState, onStart: (Long) -> Unit) {
    val screen = LocalConfiguration.current
    val width = minOf(DialWidth, screen.screenWidthDp.dp, screen.screenHeightDp.dp)
    val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val lift = if (bar > GestureBarMax) bar else 0.dp
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = lift), horizontalAlignment = Alignment.CenterHorizontally) {
            RecordButton(dial.minutes, onStart)
            AnimatedContent(
                targetState = dial.free,
                transitionSpec = { fadeIn(tween(HINT_SWAP_MS)).togetherWith(fadeOut(tween(HINT_SWAP_MS))) },
                label = "hint",
            ) { free ->
                Text(
                    stringResource(if (free) R.string.timer_hint_other else R.string.timer_hint_presets),
                    Modifier.padding(horizontal = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = NoteType,
                    textAlign = TextAlign.Center,
                )
            }
            TimerDial(dial, width, clear = bar - lift, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Record, alone and centred over the dial, in a pill that lights and swells a little under a finger. */
@Composable
private fun RecordButton(minutes: Int?, onStart: (Long) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val swell = rememberPressSwell(interaction, PILL_SWELL)
    val on = minutes != null
    val dark = isSystemInDarkTheme()
    val word = if (dark) Color.White else RecordRedDeep
    val tint = if (dark) PILL_TINT_DARK else PILL_TINT_LIGHT
    Text(
        stringResource(R.string.timer_start),
        Modifier
            .padding(top = 12.dp, bottom = 4.dp)
            .graphicsLayer {
                scaleX = swell()
                scaleY = swell()
            }
            .clip(CircleShape)
            .background(RecordRed.copy(alpha = if (on) tint else tint * PILL_OFF_ALPHA))
            .clickable(interaction, ripple(color = word), enabled = on, role = Role.Button) {
                minutes?.let { onStart(it * 60_000L) }
            }
            .padding(horizontal = 28.dp, vertical = 10.dp),
        color = if (on) word else word.copy(alpha = PILL_OFF_ALPHA),
        style = NameType,
    )
}
