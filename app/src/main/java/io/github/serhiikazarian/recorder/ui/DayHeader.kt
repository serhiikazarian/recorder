package io.github.serhiikazarian.recorder.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.serhiikazarian.recorder.R
import io.github.serhiikazarian.recorder.epochDay
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

/** How often the list looks whether the day has turned, for its Today and Yesterday. */
private const val TODAY_CHECK_MS = 60_000L

/** Day labels are drawn above the rows, so a dropping card passes behind the label's cover. */
private const val DAY_LABEL_Z = 1f

/** The wall clock, in ms. Pictures of the screen replace it with a fixed time. */
val LocalClock = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** Today as a day number, looked at again each minute while the screen is in view, so "Today" moves on at midnight. */
@Composable
internal fun rememberToday(): Long {
    val clock = LocalClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val today by produceState(epochDay(clock()), clock, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = epochDay(clock())
                delay(TODAY_CHECK_MS)
            }
        }
    }
    return today
}

/** A quiet label above each day's recordings: "Today", "Yesterday", "2 December". */
@Composable
internal fun DayHeader(day: Long, today: Long, first: Boolean, cover: () -> Float, modifier: Modifier = Modifier) {
    val label = when (day) {
        today -> stringResource(R.string.day_today)
        today - 1 -> stringResource(R.string.day_yesterday)
        else -> formatDay(LocalContext.current, day, today)
    }
    Text(
        text = label,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = NoteType,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .zIndex(DAY_LABEL_Z)
            .fillMaxWidth()
            .arrivalCover(MaterialTheme.colorScheme.background, RowGap, cover)
            .padding(start = 30.dp, end = 30.dp, top = if (first) 0.dp else 12.dp)
            .semantics { heading() },
    )
}

/** "2 December", with the year only for another year; ordered and spelled for the phone's language. */
private fun formatDay(context: Context, day: Long, today: Long): String {
    val date = LocalDate.ofEpochDay(day)
    val sameYear = date.year == LocalDate.ofEpochDay(today).year
    val year = if (sameYear) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR
    val ms = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or year)
}
