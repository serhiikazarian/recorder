package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

/** How bouncy the new speed lands (1 = no bounce). */
private const val SPEED_DAMPING = 0.4f

/** How briskly the new speed springs into place. */
private const val SPEED_STIFFNESS = 500f

/** How small the new speed starts before springing to full size. */
private const val SPEED_START_SCALE = 0.5f

/** How fast the old speed leaves. */
private const val SPEED_OUT_MS = 120

/** Narrowest the button gets, so "1×" and "1.3×" do not shift the row. */
private val SpeedMinWidth = 64.dp

/** The playback speed under the current recording's seek bar; each tap springs in the next one. */
@Composable
internal fun SpeedButton(speed: Float, onClick: () -> Unit) {
    val still = reduceMotion()
    val description = stringResource(R.string.action_speed, formatSpeed(speed))
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = SpeedMinWidth)
            .semantics { contentDescription = description },
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        AnimatedContent(
            targetState = speed,
            transitionSpec = {
                if (still) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val bounce = spring<Float>(SPEED_DAMPING, SPEED_STIFFNESS)
                    (
                        slideInVertically(spring(SPEED_DAMPING, SPEED_STIFFNESS)) { it } + fadeIn(tween(SPEED_OUT_MS)) +
                            scaleIn(bounce, initialScale = SPEED_START_SCALE)
                        ).togetherWith(slideOutVertically(tween(SPEED_OUT_MS)) { -it } + fadeOut(tween(SPEED_OUT_MS)))
                }
            },
            label = "speed",
        ) { shown ->
            Text(
                text = formatSpeed(shown),
                fontSize = 15.sp,
                fontWeight = if (shown != 1f) FontWeight.Bold else FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}
