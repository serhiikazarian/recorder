package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.formatSpeed

/** How far the skip buttons jump, back or forward. */
private const val SKIP_MS = 10_000L

/** Narrowest a transport button gets, so "1×" and "1.25×" do not shift the row. */
private val TransportMinWidth = 56.dp

/** Back 10 s, the speed, forward 10 s: between the times under the current recording's seek bar. */
@Composable
internal fun Transport(speed: Float, actions: RecorderActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val back = stringResource(R.string.action_skip_back)
        val forward = stringResource(R.string.action_skip_forward)
        val speedLabel = stringResource(R.string.action_speed, formatSpeed(speed))
        TransportButton("−10", back) { actions.skip(-SKIP_MS) }
        TransportButton(formatSpeed(speed), speedLabel, bold = speed != 1f, onClick = actions.cycleSpeed)
        TransportButton("+10", forward) { actions.skip(SKIP_MS) }
    }
}

@Composable
private fun TransportButton(text: String, description: String, bold: Boolean = false, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = TransportMinWidth)
            .semantics { contentDescription = description },
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}
