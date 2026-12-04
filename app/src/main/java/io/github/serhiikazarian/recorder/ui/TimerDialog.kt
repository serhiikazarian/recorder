package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R

/** The dial's size on a phone held upright. */
private val DialSize = 272.dp

/** The most of the screen's height the dial takes, so it still fits with the phone turned. */
private const val DIAL_HEIGHT_SHARE = 0.42f

/** How fast the hint under the dial changes. */
private const val HINT_SWAP_MS = 220

/**
 * A swipe up from the record button: how long to record, on a rotary dial. 1, 3, 5, 15, 30 or 55
 * minutes, or Other for any time up to 5 hours. Record starts it; it then stops and saves by itself.
 */
@Composable
fun TimerDialog(onStart: (Long) -> Unit, onDismiss: () -> Unit, dial: TimerDialState = rememberTimerDial()) {
    val size = minOf(DialSize, (LocalConfiguration.current.screenHeightDp * DIAL_HEIGHT_SHARE).dp)
    val minutes = dial.minutes
    AppDialog(
        title = stringResource(R.string.timer_title),
        onDismissRequest = onDismiss,
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TimerDial(dial, size)
                Spacer(Modifier.height(16.dp))
                AnimatedContent(
                    targetState = dial.free,
                    transitionSpec = { fadeIn(tween(HINT_SWAP_MS)).togetherWith(fadeOut(tween(HINT_SWAP_MS))) },
                    label = "hint",
                ) { free ->
                    Text(
                        stringResource(if (free) R.string.timer_hint_other else R.string.timer_hint_presets),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { minutes?.let { onStart(it * 60_000L) } }, enabled = minutes != null) {
                Text(stringResource(R.string.timer_start), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { NeutralButton(stringResource(R.string.action_cancel), onDismiss) },
    )
}
