package io.github.serhiikazarian.recorder

import android.content.res.Configuration.UI_MODE_NIGHT_NO
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import io.github.serhiikazarian.recorder.ui.BackgroundActions
import io.github.serhiikazarian.recorder.ui.BackgroundSetupDialog
import io.github.serhiikazarian.recorder.ui.LocalClock
import io.github.serhiikazarian.recorder.ui.MenuItem
import io.github.serhiikazarian.recorder.ui.MicrophoneActions
import io.github.serhiikazarian.recorder.ui.MicrophoneDialog
import io.github.serhiikazarian.recorder.ui.MicrophoneUi
import io.github.serhiikazarian.recorder.ui.NameType
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecordRed
import io.github.serhiikazarian.recorder.ui.RecordRedDeep
import io.github.serhiikazarian.recorder.ui.RecordRedLight
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import io.github.serhiikazarian.recorder.ui.ShutterButton
import io.github.serhiikazarian.recorder.ui.TimerDialState
import io.github.serhiikazarian.recorder.ui.TimerPanel
import io.github.serhiikazarian.recorder.ui.TipsCard
import io.github.serhiikazarian.recorder.ui.Waveform
import io.github.serhiikazarian.recorder.ui.rememberTimerDial

// Renders the real screens without a phone:
//   ./gradlew updateDebugScreenshotTest
// The images land in app/src/screenshotTestDebug/reference, and every push checks the
// screens still match them. The home-screen widget is not pictured: the preview renderer
// cannot build its tap actions (PendingIntent), so it would only draw a blank square.

private const val NOW = 1_796_200_000_000L // 2 Dec 2026

private val sampleRecordings = listOf(
    Recording(1, Uri.parse("content://x/1"), "Інтерв’ю з міським головою", 2_734_000, NOW - 3_600_000, wav = true),
    Recording(2, Uri.parse("content://x/2"), "2026-12-01 18.42", 312_000, NOW - 62_000_000),
    Recording(
        3,
        Uri.parse("content://x/3"),
        "Репетиція, нова тема в ре мінорі",
        5_025_000,
        NOW - 190_000_000,
        wav = true,
        overdub = true,
    ),
    Recording(4, Uri.parse("content://x/4"), "2026-11-28 09.05", 48_000, NOW - 380_000_000, overdub = true),
)

/**
 * A take as the phone hands it over, oldest first, a digit per level: 9 is pinned at the ceiling, lower digits are
 * the dips and pauses. Words of talk, with one loud stretch held for three seconds (in view sideways).
 */
private const val SAMPLE = "11999989999119999911" + "9999999999999999999999999999999999999999999999999" +
    "211999919999998921991299999999999989999919998999199"

private val sampleLevels = FloatArray(SAMPLE.length) { (SAMPLE[it] - '0') / 9f }

private fun active(elapsedMs: Long, paused: Boolean) = RecState.Active(
    uri = Uri.parse("content://x/9"),
    name = "2026-12-02 11.20",
    accumulatedMs = elapsedMs,
    resumedAt = if (paused) null else SystemClock.elapsedRealtime(),
)

/** Every button does nothing in a picture. */
private val noActions = RecorderActions(
    record = {},
    recordFor = {},
    stop = {},
    pause = {},
    resume = {},
    discard = {},
    togglePlay = {},
    playFrom = { _, _ -> },
    seek = {},
    hold = {},
    scrub = { _, _ -> },
    stopAt = {},
    cycleSpeed = {},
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
    openMicrophone = {},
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
    search: String? = null,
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
                initialSearch = search,
            )
        }
    }
}

/** A phone that still needs setting up: earlier recordings, battery optimization on, Live updates off. */
private val unsetPhone = BackgroundStatus(
    earlier = false,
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

/** The largest system font: every word must still fit, none broken mid-word. */
@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 915, fontScale = 2f)
private annotation class PhoneLargeFont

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

/** Recording over the first recording, which plays underneath, 60% of it so far in orange; the list is locked. */
@PreviewTest
@PhoneDark
@Composable
fun Overdubbing() = Screen(
    state = active(1_640_400, paused = false),
    playback = PlaybackUi(1, true, { 1_640_400 }, 2_734_000, overdubId = 1, overdubMs = { 1_640_400 }),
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

/** ⋮ > Search, narrowing the list to the names with "2026" in them. */
@PreviewTest
@PhoneDark
@Composable
fun Searching() = Screen(search = "2026")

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

@PreviewTest
@PhoneLargeFont
@Composable
fun LibraryLargeFont() = Screen(playback = PlaybackUi(1, true, { 1_012_000 }, 2_734_000))

@PreviewTest
@PhoneLargeFont
@Composable
fun SetupGuideLargeFont() {
    Screen(background = unsetPhone)
    RecorderTheme { BackgroundSetupDialog(unsetPhone, BackgroundActions()) }
}

/**
 * The timer's panel where its sheet puts it, at the bottom over the dimmed screen. Drawn without the sheet itself:
 * a still picture cannot wait for it to slide in.
 */
@Composable
private fun TimerPicture(dial: TimerDialState) {
    Screen()
    RecorderTheme {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)), Alignment.BottomCenter) {
            TimerPanel(dial, {})
        }
    }
}

/** Temporary: soft Record pills with more contrast, dark. */
@PreviewTest
@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_YES, widthDp = 412, heightDp = 600)
@Composable
fun ZPillsDark() = Pills()

/** Temporary: the same, light. */
@PreviewTest
@Preview(locale = "uk", uiMode = UI_MODE_NIGHT_NO, widthDp = 412, heightDp = 600)
@Composable
fun ZPillsLight() = Pills()

@Composable
private fun Pills() = RecorderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Pill("A (4.36)", RecordRed.copy(alpha = 0.16f), RecordRed)
            Pill("D", RecordRed.copy(alpha = 0.28f), RecordRedLight)
            Pill("E", RecordRed.copy(alpha = 0.40f), Color.White)
            Pill("F", RecordRed.copy(alpha = 0.55f), Color.White)
            val dark = isSystemInDarkTheme()
            val strong = RecordRed.copy(alpha = 0.55f)
            Pill("G", if (dark) strong else RecordRed.copy(alpha = 0.16f), if (dark) Color.White else RecordRedDeep)
            Pill("H", if (dark) strong else RecordRedDeep, Color.White)
        }
    }
}

@Composable
private fun Pill(label: String, fill: Color, text: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(110.dp), color = Color.Gray)
        Text(
            "Записати",
            Modifier.clip(CircleShape).background(fill).padding(horizontal = 28.dp, vertical = 10.dp),
            color = text,
            style = NameType,
        )
    }
}

/** A swipe up from record: the timed recording dial at 5 minutes. */
@PreviewTest
@PhoneDark
@Composable
fun TimerDialPresets() {
    TimerPicture(rememberTimerDial())
}

/** The dial turned to Other and on to 1 hour 25 minutes, in the light theme. */
@PreviewTest
@PhoneLight
@Composable
fun TimerDialOtherLight() {
    TimerPicture(rememberTimerDial(otherMinutes = 85))
}

/** A timed recording: the time it stops at shows under the timer. */
@PreviewTest
@PhoneDark
@Composable
fun RecordingTimed() = Screen(state = active(42_300, paused = false).copy(limitMs = 120_000))

/** ⋮ with Music mode on, glowing; the items drawn as the menu draws them, without the popup. */
@PreviewTest
@PhoneDark
@Composable
fun MenuMusicOn() {
    Screen()
    RecorderTheme {
        // Under the ⋮, which sits below the title's empty space at the top of the list.
        Box(Modifier.fillMaxSize().padding(top = 283.dp, end = 12.dp), contentAlignment = Alignment.TopEnd) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.width(IntrinsicSize.Max).padding(vertical = 8.dp)) {
                    MenuItem(R.string.background_title, R.drawable.ic_battery) {}
                    MenuItem(R.string.mic_title, R.drawable.ic_mic) {}
                    MenuItem(R.string.music_mode, R.drawable.ic_music, lit = true) {}
                    MenuItem(R.string.action_search, R.drawable.ic_search) {}
                    MenuItem(R.string.action_bookmarked_only, R.drawable.ic_bookmark_menu, checked = false) {}
                    MenuItem(R.string.action_updates, R.drawable.ic_update) {}
                    MenuItem(R.string.action_tips, R.drawable.ic_bulb) {}
                }
            }
        }
    }
}

/** The record button's welcome light on a new open, caught at a quarter, half and three quarters of its way. */
@PreviewTest
@Preview(uiMode = UI_MODE_NIGHT_YES, widthDp = 380, heightDp = 140)
@Composable
fun RecordWelcome() = RecorderTheme {
    Row(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        Arrangement.SpaceEvenly,
        Alignment.CenterVertically,
    ) {
        listOf(0.25f, 0.5f, 0.75f).forEach { at -> ShutterButton(recording = false, onClick = {}, welcome = { at }) }
    }
}

/** ⋮ > Tips: the first tip, over the list. */
@PreviewTest
@PhoneDark
@Composable
fun Tips() {
    Screen()
    RecorderTheme { TipsCard {} }
}

@PreviewTest
@PhoneLight
@Composable
fun TipsLight() {
    Screen()
    RecorderTheme { TipsCard {} }
}

@PreviewTest
@PhoneLargeFont
@Composable
fun TipsLargeFont() {
    Screen()
    RecorderTheme { TipsCard {} }
}

/** ⋮ > Microphone with a USB microphone plugged in and chosen. */
@PreviewTest
@PhoneDark
@Composable
fun MicrophoneChoice() {
    Screen()
    RecorderTheme { MicrophoneDialog(sampleMicrophones, MicrophoneActions()) }
}

/** ⋮ > Microphone options with WAV on. */
@PreviewTest
@PhoneDark
@Composable
fun MicrophoneWav() {
    Screen()
    RecorderTheme {
        MicrophoneDialog(MicrophoneUi(inputs = emptyList(), chosen = null, wav = true), MicrophoneActions())
    }
}

/** ⋮ > Microphone options on a phone that cannot record WAV: the switch greyed out, with a word why. */
@PreviewTest
@PhoneDark
@Composable
fun MicrophoneNoWav() {
    Screen()
    RecorderTheme {
        MicrophoneDialog(
            MicrophoneUi(inputs = emptyList(), chosen = null, wavPossible = false),
            MicrophoneActions(),
        )
    }
}

/** ⋮ > Microphone with nothing plugged in: the hint to plug one in. */
@PreviewTest
@PhoneDark
@Composable
fun MicrophoneNone() {
    Screen()
    RecorderTheme { MicrophoneDialog(MicrophoneUi(inputs = emptyList(), chosen = null), MicrophoneActions()) }
}

private val sampleMicrophones = MicrophoneUi(
    inputs = listOf(AudioInput.Input("usb", "USB Audio Device")),
    chosen = "usb",
)

/**
 * Google Play's icon: the launcher icon's visible middle (72 of its 108 dp), square; Play rounds the corners.
 * `python3 tools/store.py` turns it and the two below into the store's exact sizes.
 */
@PreviewTest
@Preview(widthDp = 200, heightDp = 200)
@Composable
fun StoreIcon() = LauncherIcon(Modifier.fillMaxSize())

/** Google Play's feature graphic, without words, so it suits both languages: the icon and a take's live waveform. */
@PreviewTest
@Preview(uiMode = UI_MODE_NIGHT_YES, widthDp = 512, heightDp = 250)
@Composable
fun StoreFeature() = RecorderTheme {
    Row(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 40.dp),
        Arrangement.spacedBy(24.dp),
        Alignment.CenterVertically,
    ) {
        LauncherIcon(Modifier.size(128.dp).clip(RoundedCornerShape(30.dp)))
        Waveform(
            levels = { sampleLevels },
            scale = LevelScale.SPEECH,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).height(140.dp),
        )
        ShutterButton(recording = true, onClick = {})
    }
}

/** The adaptive launcher icon's two layers, cut to the part a launcher shows. */
@Composable
private fun LauncherIcon(modifier: Modifier) = BoxWithConstraints(modifier.clipToBounds(), Alignment.Center) {
    val layer = Modifier.requiredSize(maxWidth * 1.5f)
    Image(painterResource(R.drawable.ic_launcher_background), null, layer)
    Image(painterResource(R.drawable.ic_launcher_foreground), null, layer)
}
