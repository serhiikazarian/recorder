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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

/** Narrowest the pill gets, so "1×" and "1.3×" do not shift the row. */
private val SpeedMinWidth = 44.dp

/** The pill's height, the times centred on it; a large system font makes it taller, never cutting the speed. */
private val SpeedHeight = 22.dp

/** Room between the speed and the pill's ends. */
private val SpeedPadding = 10.dp

/** Thickness of the pill's outline. */
private val SpeedOutline = 1.dp

/** How strongly a speed other than 1× tints the inside of the pill, over its accent outline and number. */
private const val SPEED_FILL_ALPHA = 0.14f

/**
 * How far right the speed sits from the pill's centre, so it looks centred: the digits carry the weight on the left
 * and the light × the right, so centred by its box it looked off to the left (Serj on 2.27, measured on his picture).
 */
private val SpeedOpticalShift = 1.dp

/**
 * The playback speed under the current recording's seek bar, in a pill outline; each tap springs in the next one. A
 * speed other than 1× lights the pill in the speed accent, so a changed speed is seen at a glance.
 */
@Composable
internal fun SpeedButton(speed: Float, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val still = reduceMotion()
    val haptics = LocalHapticFeedback.current
    val description = stringResource(R.string.action_speed, formatSpeed(speed))
    val accent = MaterialTheme.colorScheme.secondary
    val changed = speed != 1f
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = SpeedMinWidth, minHeight = SpeedHeight)
            .clip(CircleShape)
            .background(if (changed) accent.copy(alpha = SPEED_FILL_ALPHA) else Color.Transparent)
            .border(SpeedOutline, if (changed) accent else MaterialTheme.colorScheme.outline, CircleShape)
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onClick()
            }
            .semantics { contentDescription = description }
            .padding(horizontal = SpeedPadding),
        contentAlignment = Alignment.Center,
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
            modifier = Modifier.offset(x = SpeedOpticalShift),
            label = "speed",
        ) { shown ->
            Text(
                text = formatSpeed(shown),
                color = if (shown != 1f) accent else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (shown != 1f) FontWeight.Bold else FontWeight.Medium,
                style = PillType.merge(Digits),
            )
        }
    }
}
