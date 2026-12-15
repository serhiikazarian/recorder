package io.github.serhiikazarian.recorder.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.AudioInput
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Updater

/**
 * How far the title's ⋮ and the categories' × stand from the edge: the card's 16 dp inset + its row's 4 dp,
 * so they line up with the cards' ⋮.
 */
internal val EndColumn = 20.dp

/** How fast the title fades out under the selection bar and back in. */
private const val HEADER_FADE_MS = 180

/** How far the title's ⋮ sits below the title's middle, to look level with its letters (Serj, 2.11). */
private val HeaderMoreDrop = 4.dp

/**
 * The title under its empty [space], fading out while [hidden] under the selection bar instead of
 * peeking out below it.
 */
@Composable
internal fun FadingHeader(hidden: Boolean, space: Dp, actions: RecorderActions, filter: ListFilter) {
    val headerAlpha by animateFloatAsState(if (hidden) 0f else 1f, tween(HEADER_FADE_MS), label = "header")
    Header(
        onSetup = actions.openBackgroundSetup,
        onMicrophone = actions.openMicrophone,
        onUpdates = actions.checkForUpdates,
        filter = filter,
        modifier = Modifier.padding(top = space).graphicsLayer { alpha = headerAlpha },
    )
}

/** ⋮ > Music mode: glows while on. The menu stays open, so the glow is seen at once; the next recording uses it. */
@Composable
private fun MusicModeItem() {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var on by remember { mutableStateOf(AudioInput.music(context)) }
    MenuItem(R.string.music_mode, R.drawable.ic_music, lit = on) {
        on = !on
        haptics.toggle(on)
        AudioInput.setMusic(context, on)
    }
}

@Composable
private fun Header(
    onSetup: () -> Unit,
    onMicrophone: () -> Unit,
    onUpdates: () -> Unit,
    filter: ListFilter,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.padding(start = 24.dp, end = EndColumn, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            color = MaterialTheme.colorScheme.onSurface,
            style = TitleType,
            modifier = Modifier.weight(1f),
        )
        // The screen-off setup lives here, so it stays reachable after the banner has gone.
        var menuOpen by remember { mutableStateOf(false) }
        var tips by rememberSaveable { mutableStateOf(false) }
        Box {
            MoreButton(onClick = { menuOpen = true }, Modifier.offset(y = HeaderMoreDrop))
            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                // Stays first (Serj).
                MenuItem(R.string.action_search, R.drawable.ic_search) {
                    menuOpen = false
                    filter.openSearch()
                }
                MenuItem(R.string.action_categories, R.drawable.ic_category, checked = filter.categories) {
                    menuOpen = false
                    if (filter.categories) filter.closeCategories() else filter.categories = true
                }
                MenuItem(R.string.background_title, R.drawable.ic_battery) {
                    menuOpen = false
                    onSetup()
                }
                MenuItem(R.string.mic_title, R.drawable.ic_mic) {
                    menuOpen = false
                    onMicrophone()
                }
                MusicModeItem()
                MenuItem(R.string.action_bookmarked_only, R.drawable.ic_bookmark_menu, checked = filter.bookmarks) {
                    menuOpen = false
                    filter.bookmarks = !filter.bookmarks
                }
                if (Updater.ENABLED) {
                    MenuItem(R.string.action_updates, R.drawable.ic_update) {
                        menuOpen = false
                        onUpdates()
                    }
                }
                // Stays last (Serj).
                MenuItem(R.string.action_tips, R.drawable.ic_bulb) {
                    menuOpen = false
                    tips = true
                }
            }
        }
        if (tips) TipsCard(onDismiss = { tips = false })
    }
}
