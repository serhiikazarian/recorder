package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.Recording
import io.github.serhiikazarian.recorder.SoundTag

/** Space between the category chips. */
private val ChipGap = 8.dp

/** Room inside a category chip around its letters and count. */
private val ChipPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

/** Space between a chip's letters and its count. */
private val ChipCountGap = 6.dp

/** How strongly a chosen chip is filled with the pink (1 = solid). */
private const val CHOSEN_ALPHA = 0.22f

/**
 * What the list shows, from the ⋮ menu: only the bookmarked recordings while [bookmarks] is on, only those with
 * [search]'s words in their name while it is open (not null), and only those that sound like [category] while
 * [categories] is open and one is chosen. What each sounds like shows on its card only while [categories] is open.
 */
@Stable
internal class ListFilter(bookmarks: Boolean, search: String?, categories: Boolean, category: SoundTag?) {
    var bookmarks by mutableStateOf(bookmarks)
    var search by mutableStateOf(search)
    var categories by mutableStateOf(categories)
    var category by mutableStateOf(category)

    /** Search was just chosen in the menu: its field takes the keyboard once. */
    var typing by mutableStateOf(false)

    /** Why an empty list is empty, said in its place; nothing when there are no recordings at all. */
    val emptyNote: Int?
        get() = when {
            !search.isNullOrBlank() || category != null -> R.string.search_empty
            bookmarks -> R.string.bookmarks_empty
            else -> null
        }

    /** Everything [shown] goes by. */
    val choices get() = listOf(bookmarks, search, category)

    fun shown(list: List<Recording>): List<Recording> {
        val words = search.orEmpty().trim()
        if (!bookmarks && words.isEmpty() && category == null) return list
        return list.filter {
            (it.bookmarked || !bookmarks) &&
                it.name.contains(words, ignoreCase = true) &&
                (category == null || it.heard == category)
        }
    }

    fun openSearch() {
        search = search ?: ""
        typing = true
    }

    fun closeCategories() {
        categories = false
        category = null
    }
}

/**
 * Kept while the phone turns, not once the app closes, so a fresh start shows everything. A new recording turns
 * both off, so it is seen dropping in.
 */
@Composable
internal fun rememberListFilter(arrival: Arrival, search: String?, category: SoundTag?): ListFilter {
    val saver = listSaver<ListFilter, Any?>({ listOf(it.bookmarks, it.search, it.categories, it.category?.name) }) {
        ListFilter(it[0] as Boolean, it[1] as String?, it[2] as Boolean, (it[3] as String?)?.let(SoundTag::valueOf))
    }
    val filter = rememberSaveable(saver = saver) { ListFilter(false, search, categories = category != null, category) }
    LaunchedEffect(arrival.id) {
        if (arrival.id == null) return@LaunchedEffect
        filter.bookmarks = false
        filter.search = null
        filter.closeCategories()
    }
    return filter
}

/**
 * ⋮ > Categories: a row above the list of what the recordings sound like ([SoundTag]), each with how many there are.
 * A tap shows only those, a second tap all again; × closes the row and the whole list is back.
 */
@Composable
internal fun CategoryRow(filter: ListFilter, all: List<Recording>, modifier: Modifier) {
    val counts = remember(all) { all.mapNotNull { it.heard }.groupingBy { it }.eachCount() }
    // A chosen category whose last recording is gone (deleted) is let go, so the whole list is back.
    LaunchedEffect(counts) { if (all.isNotEmpty() && filter.category !in counts) filter.category = null }
    Row(modifier.padding(start = CardInset).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val scroll = rememberScrollState()
        Row(
            Modifier.weight(1f).fadeEnd { scroll.canScrollForward }.horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(ChipGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (counts.isEmpty()) {
                Text(stringResource(R.string.categories_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SoundTag.entries.filter { it in counts }.forEach { tag ->
                CategoryChip(tag, counts.getValue(tag), chosen = filter.category == tag) {
                    filter.category = tag.takeIf { filter.category != tag }
                }
            }
        }
        IconButton(onClick = filter::closeCategories, Modifier.padding(end = EndColumn)) {
            Icon(
                painterResource(R.drawable.ic_close),
                stringResource(R.string.action_close_categories),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A category's name on its chip: a whole word (Serj: "full words ... з маленьких літер"), an overdub's овердаб. */
private val SoundTag.word: Int
    get() = when (this) {
        SoundTag.VOICE -> R.string.category_voice
        SoundTag.MUSIC -> R.string.category_music
        SoundTag.NOISE -> R.string.category_noise
        SoundTag.SILENCE -> R.string.category_silence
        SoundTag.OVERDUB -> R.string.category_overdub
    }

/** One category: its [word], pink (an overdub's cyan), and how many recordings are in it, lit while [chosen]. */
@Composable
private fun CategoryChip(tag: SoundTag, count: Int, chosen: Boolean, onClick: () -> Unit) {
    val color = tag.color
    val fill = if (chosen) color.copy(alpha = CHOSEN_ALPHA) else MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        Modifier
            .clip(CircleShape)
            .background(fill)
            .toggleable(value = chosen, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(ChipPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(tag.word), color = color, style = BodyType.copy(fontWeight = FontWeight.Medium))
        Text(
            text = count.toString(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = SmallType,
            modifier = Modifier.padding(start = ChipCountGap),
        )
    }
}

/**
 * ⋮ > Search: a field above the list that narrows it to the names holding what is typed. The keyboard's search key
 * puts the keyboard away; × closes the search and the whole list is back.
 */
@Composable
internal fun SearchField(filter: ListFilter, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(filter.typing) {
        if (filter.typing) focus.requestFocus()
        filter.typing = false
    }
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = filter.search.orEmpty(),
        onValueChange = { filter.search = it },
        modifier = modifier
            .padding(horizontal = CardInset)
            .fillMaxWidth()
            .focusRequester(focus),
        textStyle = BodyType,
        placeholder = { Text(stringResource(R.string.action_search), style = BodyType) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            IconButton(
                onClick = {
                    keyboard?.hide()
                    filter.search = null
                },
            ) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close_search))
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = fill,
            unfocusedContainerColor = fill,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = MaterialTheme.colorScheme.onSurface,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    )
}
