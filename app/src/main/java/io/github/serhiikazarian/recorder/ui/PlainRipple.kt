package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

/** How fast the press shade spreads from the finger across the whole surface. */
private const val RIPPLE_SPREAD_MS = 300

/** How fast the press shade comes up under the finger. */
private const val RIPPLE_IN_MS = 80

/** How fast the press shade fades once the finger lifts. */
private const val RIPPLE_OUT_MS = 200

/** How strong the press shade is at its fullest (1 = solid). */
private const val RIPPLE_ALPHA = 0.1f

/**
 * A press ripple in one even [color], drawn here instead of by the system: Android draws its own
 * ripple with a sparkle of noise, which looks like a grainy glitch on a card held down (1.93).
 */
internal data class PlainRipple(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PlainRippleNode(interactionSource, color)
}

private class PlainRippleNode(
    private val interactions: InteractionSource,
    private val color: Color,
) : Modifier.Node(),
    DrawModifierNode {
    private val spread = Animatable(0f)
    private val shade = Animatable(0f)
    private var finger = Offset.Zero

    override fun onAttach() {
        coroutineScope.launch {
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        finger = interaction.pressPosition
                        launch {
                            spread.snapTo(0f)
                            spread.animateTo(1f, tween(RIPPLE_SPREAD_MS, easing = EaseOutSoft))
                        }
                        launch { shade.animateTo(RIPPLE_ALPHA, tween(RIPPLE_IN_MS)) }
                    }

                    // Full first, so even the quickest tap shows before it fades.
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch {
                        shade.snapTo(RIPPLE_ALPHA)
                        shade.animateTo(0f, tween(RIPPLE_OUT_MS))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (shade.value == 0f) return
        // Far enough to cover the surface from wherever the finger is.
        val reach = hypot(max(finger.x, size.width - finger.x), max(finger.y, size.height - finger.y))
        drawCircle(color, radius = reach * spread.value, center = finger, alpha = shade.value)
    }
}
