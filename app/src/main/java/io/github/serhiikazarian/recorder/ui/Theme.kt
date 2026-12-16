package io.github.serhiikazarian.recorder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The record button's red, also the theme's primary colour: the current recording, the playback dot. */
val RecordRed = Color(0xFFE5483A)

/** The record red lit from above, for the top of the glossy red button. */
val RecordRedLight = Color(0xFFF2695C)

/** The record red in shade, for the bottom of the glossy red button. */
val RecordRedDeep = Color(0xFFC93427)

/** A warm golden yellow for bookmarks, deep enough to read on the light cards too. */
val BookmarkYellow = Color(0xFFF4B400)

/** Between the bookmark yellow and the record red: the middle step of a loud bar in the live waveform. */
val LoudOrange = Color(0xFFEE7D1C)

/** What a recording sounds like (its "vox", "mus"...): Serj's coral rose, apart from the wav orange and the odb cyan. */
val HeardPink = Color(0xFFF06478)

private val Dark = darkColorScheme(
    primary = RecordRed,
    onPrimary = Color.White,
    secondary = Color(0xFF7AA2FF), // a playback speed other than 1×: Serj's periwinkle
    tertiary = Color(0xFF02CCF0), // an overdub's mark: Serj's cyan
    background = Color(0xFF0B0B0C),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF0B0B0C),
    onSurface = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFF9D9DA6),
    surfaceContainerLow = Color(0xFF141416),
    surfaceContainer = Color(0xFF19191B),
    surfaceContainerHigh = Color(0xFF232326),
    surfaceContainerHighest = Color(0xFF2D2D31),
    inverseSurface = Color(0xFFF4F4F5),
    inverseOnSurface = Color(0xFF141416),
    outline = Color(0xFF5B5B63),
    outlineVariant = Color(0xFF2E2E33),
    error = RecordRed,
)

private val Light = lightColorScheme(
    primary = RecordRed,
    onPrimary = Color.White,
    secondary = Color(0xFF3D68D8), // a playback speed other than 1×: Serj's periwinkle, deeper for the white cards
    tertiary = Color(0xFF0296B1), // an overdub's mark: Serj's cyan, deeper to read on the white cards
    background = Color(0xFFF4F3F0),
    onBackground = Color(0xFF141416),
    surface = Color(0xFFF4F3F0),
    onSurface = Color(0xFF141416),
    onSurfaceVariant = Color(0xFF6A6A72),
    surfaceContainerLow = Color(0xFFFAFAF8),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEBEAE6),
    surfaceContainerHighest = Color(0xFFE2E1DC),
    inverseSurface = Color(0xFF1D1D20),
    inverseOnSurface = Color(0xFFF4F4F5),
    outline = Color(0xFF8A8A92),
    outlineVariant = Color(0xFFD9D8D3),
    error = RecordRed,
)

@Composable
fun RecorderTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
