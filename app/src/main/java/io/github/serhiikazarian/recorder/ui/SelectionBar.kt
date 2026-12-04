package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording

/** How softly the selection bar springs down into place (1 = no bounce). */
private const val BAR_DAMPING = 0.85f

/** How briskly the selection bar springs down into place. */
private const val BAR_STIFFNESS = 420f

/** How fast the selection bar fades in and out. */
private const val BAR_FADE_MS = 160

/** How fast the selection bar slides away. */
private const val BAR_SLIDE_OUT_MS = 200

/** How fast the selected count rolls in and fades in. */
private const val ROLL_MS = 200

/** How fast the old selected count rolls away. */
private const val ROLL_OUT_MS = 160

/** How fast the old selected count fades out. */
private const val ROLL_FADE_OUT_MS = 120

/** How fast the select-all button lights up and dims. */
private const val SELECT_ALL_LIGHT_MS = 200

/**
 * The selection bar, sliding down over the title, so the cards never jump when selection starts.
 * Shown while anything is [selected], [top] px down the screen, where the title is.
 */
@Composable
internal fun SelectionOverlay(
    selected: Set<Long>,
    list: List<Recording>,
    onSelect: (Set<Long>) -> Unit,
    onShare: (List<Recording>) -> Unit,
    onDelete: () -> Unit,
    top: () -> Int,
) {
    val selecting = selected.isNotEmpty()
    // The count is remembered so the bar does not read "0 selected" while it slides away.
    val lastCount = remember { IntArray(1) { 1 } }
    if (selecting) lastCount[0] = selected.size
    AnimatedVisibility(
        visible = selecting,
        modifier = Modifier.offset { IntOffset(0, top()) },
        enter = slideInVertically(spring(BAR_DAMPING, BAR_STIFFNESS)) { -it } + fadeIn(tween(BAR_FADE_MS)),
        exit = slideOutVertically(tween(BAR_SLIDE_OUT_MS, easing = EaseOutSoft)) { -it } + fadeOut(tween(BAR_FADE_MS)),
    ) {
        val allSelected = list.isNotEmpty() && selected.size >= list.size
        SelectionBar(
            count = lastCount[0],
            allSelected = allSelected,
            onClose = { onSelect(emptySet()) },
            onSelectAll = { onSelect(if (allSelected) emptySet() else list.mapTo(HashSet()) { it.id }) },
            onShare = { onShare(list.filter { it.id in selected }) },
            onDelete = onDelete,
        )
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(background)
                // Takes every touch on the bar, so nothing underneath reacts to it.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton(R.drawable.ic_close, R.string.action_close_selection, onClose)
            Spacer(Modifier.width(4.dp))
            SelectedCount(count, Modifier.weight(1f))
            // Lit up while everything is selected; pressing it then clears the selection.
            val lit by animateColorAsState(
                if (allSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                tween(SELECT_ALL_LIGHT_MS),
                label = "selectAll",
            )
            BarButton(
                icon = R.drawable.ic_select_all,
                label = if (allSelected) R.string.action_deselect_all else R.string.action_select_all,
                onClick = onSelectAll,
                modifier = Modifier.background(lit, CircleShape),
            )
            BarButton(R.drawable.ic_share, R.string.action_share, onShare)
            BarButton(R.drawable.ic_delete, R.string.action_delete, onDelete)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(Brush.verticalGradient(listOf(background, background.copy(alpha = 0f)))),
        )
    }
}

/** "2 selected", the number rolling up when it grows and down when it shrinks. */
@Composable
private fun SelectedCount(count: Int, modifier: Modifier) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            val up = targetState > initialState
            val enter = slideInVertically(tween(ROLL_MS, easing = EaseOutSoft)) { if (up) it / 2 else -it / 2 }
            val exit = slideOutVertically(tween(ROLL_OUT_MS)) { if (up) -it / 2 else it / 2 }
            (enter + fadeIn(tween(ROLL_MS))).togetherWith(exit + fadeOut(tween(ROLL_FADE_OUT_MS)))
        },
        modifier = modifier,
        label = "count",
    ) { shown ->
        Text(
            text = pluralStringResource(R.plurals.selected_count, shown, shown),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BarButton(icon: Int, label: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(label),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}
