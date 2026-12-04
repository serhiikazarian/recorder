package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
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
import androidx.compose.ui.unit.sp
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

/** The menu's items, so a finger dragged through the menu can tell when it reaches another one. */
private val LocalMenuTicks = staticCompositionLocalOf<MenuTicks?> { null }

/**
 * A ⋮ menu. A finger dragged through it gives a light tick on reaching each next item.
 */
@Composable
internal fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val ticks = remember { MenuTicks() }
    val origin = remember { MenuOrigin() }
    val haptics = LocalHapticFeedback.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier
            .onGloballyPositioned { origin.coordinates = it }
            .pointerInput(ticks) {
                awaitPointerEventScope {
                    while (true) {
                        // Watched before the items see it, and never consumed: their taps work as ever.
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                        val y = origin.coordinates?.localToWindow(change.position)?.y
                        when {
                            !change.pressed -> ticks.lifted()
                            y != null && ticks.moved(y) -> haptics.performHapticFeedback(
                                HapticFeedbackType.SegmentFrequentTick,
                            )
                        }
                    }
                }
            },
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        CompositionLocalProvider(LocalMenuTicks provides ticks) { content() }
    }
}

/** Where the menu is on screen, kept without recomposing anything. */
private class MenuOrigin {
    var coordinates: LayoutCoordinates? = null
}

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
        text = { Text(stringResource(label), fontSize = 16.sp, color = tint) },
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
            .menuTick()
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

/** A soft red light behind an icon, fading out around it. */
private fun Modifier.glow(): Modifier = drawBehind {
    val reach = GlowReach.toPx()
    drawCircle(
        Brush.radialGradient(listOf(RecordRed.copy(alpha = GLOW_ALPHA), Color.Transparent), center, reach),
        reach,
    )
}

/** Tells the menu where this item is, for the ticks of a dragged finger. */
@Composable
private fun Modifier.menuTick(): Modifier {
    val ticks = LocalMenuTicks.current ?: return this
    val key = remember { Any() }
    DisposableEffect(ticks, key) { onDispose { ticks.forget(key) } }
    return onGloballyPositioned { ticks.place(key, it.boundsInWindow().top, it.boundsInWindow().bottom) }
}

/**
 * Which item of a menu a dragged finger is on, by the items' tops and bottoms on screen. [moved] answers true once
 * each time the finger reaches another item, never for the one it came down on.
 */
internal class MenuTicks {
    private val items = HashMap<Any, ClosedFloatingPointRange<Float>>()
    private var current: Any? = null

    fun place(key: Any, top: Float, bottom: Float) {
        items[key] = top..bottom
    }

    fun forget(key: Any) {
        items.remove(key)
    }

    /** The finger is at [y]; true when it has just reached another item. Between items, it is still on the last. */
    fun moved(y: Float): Boolean {
        val now = items.entries.firstOrNull { y in it.value }?.key ?: return false
        val tick = current != null && now != current
        current = now
        return tick
    }

    /** The finger came up: the next touch starts afresh. */
    fun lifted() {
        current = null
    }
}
