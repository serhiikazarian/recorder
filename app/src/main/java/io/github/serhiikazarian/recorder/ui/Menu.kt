package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.serhiikazarian.recorder.R

/**
 * The room around a menu item's text. A one-line item keeps its 48 dp height; one that wraps to two
 * lines gets the same space above and below, instead of touching its neighbours.
 */
private val MenuItemPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)

/** How far the glow of a lit item reaches around its icon. */
private val GlowReach = 22.dp

/** How strong the glow of a lit item is at its centre. */
private const val GLOW_ALPHA = 0.45f

/** How strong the shade is on the item a finger is on (1 = solid). */
private const val HELD_ALPHA = 0.12f

/** How far a ⋮'s press shade spreads from the dots: a little past the button, well inside a card. */
private val MoreReach = 26.dp

/** The ⋮ button's round face, as a Material icon button's; its touch area is the usual 48 dp round it. */
private val MoreSize = 40.dp

/** The open menu's touch, so each item can tell it where it is and what it does. */
private val LocalMenuTouch = staticCompositionLocalOf<MenuTouch?> { null }

/**
 * A ⋮ menu. The item under a finger is shaded; dragged through the menu, the shade moves with a light tick on
 * reaching each next item, and letting go chooses the shaded one. Off the menu nothing is shaded or chosen.
 */
@Composable
internal fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val touch = remember { MenuTouch() }
    val scroll = rememberScrollState()
    // Leaving the app closes it: left open, it was still open on coming back, from the recording's pill say.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (expanded) onDismissRequest() }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.menuTouch(touch, scroll),
        scrollState = scroll,
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        CompositionLocalProvider(LocalMenuTouch provides touch) { content() }
    }
}

/** A finger on a menu: where the menu and its items are on screen, and the item it is on, shaded. */
private class MenuTouch {
    val ticks = MenuTicks<State<() -> Unit>>()
    var coordinates: LayoutCoordinates? = null
    var held: State<() -> Unit>? by mutableStateOf(null)
}

/**
 * Follows a finger over the menu. The menu takes the touch before its items see it, so only the item under the
 * finger is shaded and nothing is chosen twice. A menu too tall for the screen is left alone: a drag scrolls it
 * and ticks, and its items are tapped as ever.
 */
@Composable
private fun Modifier.menuTouch(touch: MenuTouch, scroll: ScrollState): Modifier {
    val haptics = LocalHapticFeedback.current
    return onGloballyPositioned { touch.coordinates = it }.pointerInput(touch, scroll) {
        awaitPointerEventScope {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                val whole = !scroll.canScrollForward && !scroll.canScrollBackward
                // A touch the system takes away (a back swipe) arrives consumed: it chooses nothing.
                val letGo = whole && change.changedToUp()
                if (whole) change.consume()
                val at = change.position
                val inside = at.x in 0f..size.width.toFloat() && at.y in 0f..size.height.toFloat()
                val y = touch.coordinates?.localToWindow(at)?.y
                when {
                    !change.pressed -> touch.ticks.lifted()?.takeIf { letGo }?.value?.invoke()
                    y != null && touch.ticks.moved(y, inside) -> haptics.performHapticFeedback(
                        HapticFeedbackType.SegmentFrequentTick,
                    )
                }
                touch.held = touch.ticks.current.takeIf { whole }
            }
        }
    }
}

/**
 * The ⋮ that opens a menu. A press shows a quick round shade that spreads out from the dots and fades as the finger
 * lifts, drawn plainly instead of the system's ripple (Serj, 2.19).
 */
@Composable
internal fun MoreButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shade = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(MoreSize)
            .clickable(
                interactionSource = null,
                indication = PlainRipple(shade, reach = MoreReach, from = 0.dp),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_more),
            contentDescription = stringResource(R.string.action_more),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A switch's tick: [on] for the firmer turning-on feel, off for the softer one. */
internal fun HapticFeedback.toggle(on: Boolean) =
    performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

/**
 * A menu item with its icon. [checked] makes it an on/off switch with a tick while on; [lit] makes it one that
 * glows red while on instead.
 */
@Composable
internal fun MenuItem(label: Int, icon: Int, checked: Boolean? = null, lit: Boolean? = null, onClick: () -> Unit) {
    val glowing = lit == true
    val tint = if (glowing) RecordRed else MaterialTheme.colorScheme.onSurface
    val switch = checked ?: lit
    DropdownMenuItem(
        text = { Text(stringResource(label), style = BodyType, color = tint) },
        leadingIcon = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp).then(if (glowing) Modifier.glow() else Modifier),
            )
        },
        trailingIcon = if (checked == true) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }
        } else {
            null
        },
        onClick = onClick,
        contentPadding = MenuItemPadding,
        modifier = Modifier
            .menuItemTouch(onClick)
            // Read out as a switch, so "on" and "off" are announced.
            .then(
                if (switch != null) {
                    Modifier.semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(switch)
                    }
                } else {
                    Modifier
                },
            ),
    )
}

/** A soft red light behind an icon, fading out around it: music mode's look, in the menu and on its note. */
internal fun Modifier.glow(): Modifier = drawBehind {
    val reach = GlowReach.toPx()
    drawCircle(
        Brush.radialGradient(listOf(RecordRed.copy(alpha = GLOW_ALPHA), Color.Transparent), center, reach),
        reach,
    )
}

/** Tells the menu where this item is and what it does, and shades it while a finger is on it. */
@Composable
private fun Modifier.menuItemTouch(onClick: () -> Unit): Modifier {
    val touch = LocalMenuTouch.current ?: return this
    // The same object for as long as the item is in the menu, whatever its action becomes.
    val item = rememberUpdatedState(onClick)
    val shade = MaterialTheme.colorScheme.onSurface.copy(alpha = HELD_ALPHA)
    DisposableEffect(touch, item) { onDispose { touch.ticks.forget(item) } }
    return onGloballyPositioned { touch.ticks.place(item, it.boundsInWindow().top, it.boundsInWindow().bottom) }
        .drawBehind { if (touch.held === item) drawRect(shade) }
}

/**
 * Which item of a menu a finger is on, by the items' tops and bottoms on screen. [moved] answers true once each
 * time the finger reaches an item, never for the first one of a touch.
 */
internal class MenuTicks<T : Any> {
    private val items = HashMap<T, ClosedFloatingPointRange<Float>>()
    private var reached = false

    /** The item the finger is on; none while it is up or off the menu. */
    var current: T? = null
        private set

    fun place(key: T, top: Float, bottom: Float) {
        items[key] = top..bottom
    }

    fun forget(key: T) {
        items.remove(key)
        if (current == key) current = null
    }

    /**
     * The finger is at [y], [inside] the menu or off it; true when it has just reached an item. Between items, it
     * is still on the last; off the menu, on none, so coming back to the same item ticks again.
     */
    fun moved(y: Float, inside: Boolean): Boolean {
        val now = if (inside) items.entries.firstOrNull { y in it.value }?.key ?: current else null
        val tick = reached && now != null && now != current
        current = now
        reached = reached || now != null
        return tick
    }

    /** The finger came up: answers the item it was on, and the next touch starts afresh. */
    fun lifted(): T? = current.also {
        current = null
        reached = false
    }
}
