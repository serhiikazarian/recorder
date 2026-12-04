package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

/** How fast the press shade spreads out from the button's edge. */
private const val RIPPLE_SPREAD_MS = 200

/** How fast the press shade comes up. */
private const val RIPPLE_IN_MS = 80

/** How fast the press shade fades once the finger lifts. */
private const val RIPPLE_OUT_MS = 200

/** How strong the press shade round a button is at its fullest (1 = solid). */
private const val RIPPLE_ALPHA = 0.1f

/** How strong the even press shade across a whole surface is at its fullest: fainter, there is far more of it. */
private const val SURFACE_ALPHA = 0.07f

/**
 * A press shade in one even [color], under the content of what it is set on. With a [reach] it is a ring that
 * spreads from the edge of a round button (or from [from] off its middle) out to [reach] from the button's
 * middle; without one it lies evenly across the whole surface, all at once. It is drawn here instead of by the
 * system: Android draws its own ripple with a sparkle of noise, which looks like a grainy glitch on a card held
 * down (1.93).
 */
internal data class PlainRipple(val color: Color, val reach: Dp? = null, val from: Dp? = null) :
    IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PlainRippleNode(interactionSource, this)
}

private class PlainRippleNode(private val interactions: InteractionSource, private val look: PlainRipple) :
    Modifier.Node(),
    DrawModifierNode {
    private val spread = Animatable(0f)
    private val shade = Animatable(0f)
    private val full = if (look.reach == null) SURFACE_ALPHA else RIPPLE_ALPHA

    override fun onAttach() {
        coroutineScope.launch {
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        launch {
                            spread.snapTo(0f)
                            spread.animateTo(1f, tween(RIPPLE_SPREAD_MS, easing = EaseOutSoft))
                        }
                        launch { shade.animateTo(full, tween(RIPPLE_IN_MS)) }
                    }

                    // Full first, so even the quickest tap shows before it fades.
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch {
                        shade.snapTo(full)
                        shade.animateTo(0f, tween(RIPPLE_OUT_MS))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val reach = look.reach
        if (shade.value > 0f && reach == null) {
            drawRect(look.color, alpha = shade.value)
        } else if (shade.value > 0f && reach != null) {
            val start = look.from?.toPx() ?: (size.minDimension / 2f)
            drawCircle(look.color, radius = start + (reach.toPx() - start) * spread.value, alpha = shade.value)
        }
        drawContent()
    }
}
