package io.github.serhiikazarian.recorder

import android.content.res.Configuration.UI_MODE_NIGHT_NO
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.android.tools.screenshot.PreviewTest
import io.github.serhiikazarian.recorder.ui.BackgroundActions
import io.github.serhiikazarian.recorder.ui.BackgroundSetupDialog
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import kotlin.math.abs
import kotlin.math.sin

// Renders the real screens and the real widget layout without a phone:
//   ./gradlew updateDebugScreenshotTest
// The images land in app/src/screenshotTestDebug/reference.
//
// Known preview quirk: the widget's running timer is a framework Chronometer, which the
// preview renderer draws as "${MINUTES}:${SECONDS}". On a phone it reads 00:42.

private const val NOW = 1_796_200_000_000L // 2 Dec 2026

private val sampleRecordings = listOf(
    Recording(1, Uri.parse("content://x/1"), "Інтерв’ю з міським головою", 2_734_000, 87_400_000, NOW - 3_600_000),
    Recording(2, Uri.parse("content://x/2"), "2026-12-01 18.42", 312_000, 9_980_000, NOW - 62_000_000),
    Recording(3, Uri.parse("content://x/3"), "Репетиція, нова тема в ре мінорі", 5_025_000, 160_800_000, NOW - 190_000_000),
    Recording(4, Uri.parse("content://x/4"), "2026-11-28 09.05", 48_000, 1_540_000, NOW - 380_000_000),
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

@Composable
private fun Screen(
    state: RecState = RecState.Idle,
    list: List<Recording>? = sampleRecordings,
    playback: PlaybackUi = PlaybackUi(),
    background: BackgroundStatus = BackgroundStatus(),
    selection: Set<Long> = emptySet(),
) {
    RecorderTheme {
        RecorderScreen(state, { sampleLevels }, list, playback, SnackbarHostState(), RecorderActions(), background, selection)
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
fun Empty() = Screen(list = emptyList())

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

/** The home-screen widget in each of its states, each in a 2x1 launcher cell over a stand-in wallpaper. */
@PreviewTest
@Preview(locale = "uk", widthDp = 224, heightDp = 420)
@Composable
fun Widget() {
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF6B1C1C), Color(0xFF1B2A33), Color(0xFF2C6F7C))))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WidgetCell(RecState.Idle)
        WidgetCell(active(42_300, paused = false))
        WidgetCell(active(3_754_800, paused = true))
        WidgetCell(active(36_000_000, paused = true))
    }
}

@Composable
private fun WidgetCell(state: RecState) {
    Box(
        Modifier
            .width(176.dp)
            .height(92.dp),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                FrameLayout(context).apply {
                    addView(RecorderWidget.buildViews(context, state).apply(context, this))
                }
            },
        )
    }
}
