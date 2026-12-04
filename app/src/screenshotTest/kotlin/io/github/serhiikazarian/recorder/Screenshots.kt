package io.github.serhiikazarian.recorder

import android.content.res.Configuration.UI_MODE_NIGHT_NO
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import android.os.SystemClock
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import io.github.serhiikazarian.recorder.ui.BackgroundActions
import io.github.serhiikazarian.recorder.ui.BackgroundSetupDialog
import io.github.serhiikazarian.recorder.ui.LocalClock
import io.github.serhiikazarian.recorder.ui.LocalDropFrame
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import kotlin.math.abs
import kotlin.math.sin

// Renders the real screens without a phone:
//   ./gradlew updateDebugScreenshotTest
// The images land in app/src/screenshotTestDebug/reference, and every push checks the
// screens still match them. The home-screen widget is not pictured: the preview renderer
// cannot build its tap actions (PendingIntent), so it would only draw a blank square.

private const val NOW = 1_796_200_000_000L // 2 Dec 2026

private val sampleRecordings = listOf(
    Recording(1, Uri.parse("content://x/1"), "Інтерв’ю з міським головою", 2_734_000, NOW - 3_600_000),
    Recording(2, Uri.parse("content://x/2"), "2026-12-01 18.42", 312_000, NOW - 62_000_000),
    Recording(3, Uri.parse("content://x/3"), "Репетиція, нова тема в ре мінорі", 5_025_000, NOW - 190_000_000),
    Recording(4, Uri.parse("content://x/4"), "2026-11-28 09.05", 48_000, NOW - 380_000_000),
)

/** Something that looks like speech: bursts with pauses. */
private val sampleLevels = FloatArray(120) { i ->
    val envelope = abs(sin(i * 0.11)) * abs(sin(i * 0.043 + 1.0))
    val detail = 0.55 + 0.45 * abs(sin(i * 1.7))
    (0.18 + 0.8 * envelope * detail).toFloat().coerceIn(0f, 1f)
}

private fun active(elapsedMs: Long, paused: Boolean) = RecState.Active(
    uri = Uri.parse("content://x/9"),
    name = "2026-12-02 11.20",
    accumulatedMs = elapsedMs,
    resumedAt = if (paused) null else SystemClock.elapsedRealtime(),
)

/** Every button does nothing in a picture. */
private val noActions = RecorderActions(
    record = {},
    stop = {},
    pause = {},
    resume = {},
    discard = {},
    togglePlay = {},
    playFrom = { _, _ -> },
    seek = {},
    scrub = { _, _ -> },
    stopAt = {},
    toggleLoop = {},
    toggleBookmark = {},
    overdub = {},
    closePlayer = {},
    rename = { _, _ -> },
    copy = {},
    trim = { _, _, _ -> },
    delete = {},
    share = {},
    openBackgroundSetup = {},
    checkForUpdates = {},
    countdownTick = {},
)

@Composable
private fun Screen(
    state: RecState = RecState.Idle,
    list: List<Recording>? = sampleRecordings,
    playback: PlaybackUi = PlaybackUi(),
    background: BackgroundStatus = BackgroundStatus(),
    selection: Set<Long> = emptySet(),
) {
    // A fixed "now", so the day headers read the same whenever the pictures are made.
    CompositionLocalProvider(LocalClock provides { NOW }) {
        RecorderTheme {
            RecorderScreen(
                state = state,
                levels = { sampleLevels },
                recordings = list,
                playback = playback,
                snackbar = SnackbarHostState(),
                actions = noActions,
                background = background,
                initialSelection = selection,
            )
        }
    }
}

/** A phone that still needs setting up: battery optimization on, Live updates off. */
private val unsetPhone = BackgroundStatus(
    notifications = true,
    pill = false,
    unrestrictedBattery = false,
    backgroundRestricted = false,
    confirmed = false,
)

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 915)
private annotation class PhoneDark

@Preview(locale = "en", uiMode = UI_MODE_NIGHT_NO, widthDp = 412, heightDp = 915)
private annotation class PhoneLight

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 915, heightDp = 412)
private annotation class PhoneSideways

@PreviewTest
@PhoneDark
@Composable
fun Library() = Screen()

@PreviewTest
@PhoneDark
@Composable
fun LibraryPlaying() = Screen(playback = PlaybackUi(1, true, { 1_012_000 }, 2_734_000))

@PreviewTest
@PhoneDark
@Composable
fun Recording() = Screen(state = active(42_300, paused = false))

@PreviewTest
@PhoneDark
@Composable
fun Paused() = Screen(state = active(3_754_800, paused = true))

@PreviewTest
@PhoneLight
@Composable
fun LibraryLight() = Screen()

@PreviewTest
@PhoneLight
@Composable
fun RecordingLight() = Screen(state = active(42_300, paused = false))

@PreviewTest
@PhoneLight
@Composable
fun PausedLight() = Screen(state = active(3_754_800, paused = true))

@PreviewTest
@PhoneLight
@Composable
fun LibraryPlayingLight() = Screen(playback = PlaybackUi(1, true, { 1_012_000 }, 2_734_000))

/** Recording over the first recording, which plays quietly underneath; the list is locked. */
@PreviewTest
@PhoneDark
@Composable
fun Overdubbing() = Screen(
    state = active(42_300, paused = false),
    playback = PlaybackUi(1, true, { 42_300 }, 2_734_000, overdubId = 1),
)

/** The phone turned sideways: the controls move to a column at the side. */
@PreviewTest
@PhoneSideways
@Composable
fun Sideways() = Screen(playback = PlaybackUi(1, true, { 1_012_000 }, 2_734_000))

@PreviewTest
@PhoneSideways
@Composable
fun RecordingSideways() = Screen(state = active(42_300, paused = false))

/** Long-pressed one recording, then tapped another. */
@PreviewTest
@PhoneDark
@Composable
fun Selecting() = Screen(selection = setOf(1, 3))

@PreviewTest
@PhoneLight
@Composable
fun SelectingLight() = Screen(selection = setOf(1, 3))

@PreviewTest
@PhoneDark
@Composable
fun SetupBanner() = Screen(background = unsetPhone)

@PreviewTest
@PhoneDark
@Composable
fun SetupGuide() {
    Screen(background = unsetPhone)
    RecorderTheme { BackgroundSetupDialog(unsetPhone, BackgroundActions()) }
}

@PreviewTest
@PhoneLight
@Composable
fun SetupGuideLight() {
    Screen(background = unsetPhone)
    RecorderTheme { BackgroundSetupDialog(unsetPhone, BackgroundActions()) }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame0() {
    CompositionLocalProvider(LocalDropFrame provides (0.0f to -2.0f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame1() {
    CompositionLocalProvider(LocalDropFrame provides (0.15f to -1.8f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame2() {
    CompositionLocalProvider(LocalDropFrame provides (0.3f to -1.5f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame3() {
    CompositionLocalProvider(LocalDropFrame provides (0.45f to -1.2f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame4() {
    CompositionLocalProvider(LocalDropFrame provides (0.6f to -0.8f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame5() {
    CompositionLocalProvider(LocalDropFrame provides (0.8f to 1.2f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame6() {
    CompositionLocalProvider(LocalDropFrame provides (0.9f to 0.6f)) { Screen() }
}

@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 500)
@PreviewTest
@Composable
fun TempDropFrame7() {
    CompositionLocalProvider(LocalDropFrame provides (0.95f to -0.5f)) { Screen() }
}
