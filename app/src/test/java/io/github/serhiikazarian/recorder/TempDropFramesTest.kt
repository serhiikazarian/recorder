package io.github.serhiikazarian.recorder

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.graphics.Canvas
import io.github.serhiikazarian.recorder.ui.LocalClock
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// TEMP: renders the real stop -> drop sequence frame by frame, to look for hard edges.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-night-hdpi")
class TempDropFramesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_796_200_000_000L
    private val old = listOf(
        Recording(1, Uri.parse("content://x/1"), "Older today", 10_000, now - 3_600_000),
        Recording(2, Uri.parse("content://x/2"), "Second today", 1_000, now - 4_600_000),
        Recording(3, Uri.parse("content://x/3"), "Yesterday one", 5_000, now - 90_000_000),
    )
    private val fresh = Recording(9, Uri.parse("content://x/9"), "2026-12-04 11.03", 2_000, now - 1_000)
    private val actions = RecorderActions(
        record = {}, stop = {}, pause = {}, resume = {}, discard = {}, togglePlay = {},
        playFrom = { _, _ -> }, seek = {}, scrub = { _, _ -> }, stopAt = {}, toggleLoop = {},
        toggleBookmark = {}, overdub = {}, closePlayer = {}, rename = { _, _ -> }, copy = {},
        trim = { _, _, _ -> }, delete = {}, share = {}, openBackgroundSetup = {}, checkForUpdates = {},
        countdownTick = {},
    )

    @Test
    fun frames() {
        val state = mutableStateOf<RecState>(
            RecState.Active(Uri.parse("content://x/9"), "2026-12-04 11.03", 2_000, SystemClock.elapsedRealtime()),
        )
        val list = mutableStateOf(old)
        val dir = File("build/frames").apply { mkdirs() }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalClock provides { now }) {
                RecorderTheme {
                    RecorderScreen(
                        state = state.value,
                        levels = { FloatArray(120) { 0.4f } },
                        recordings = list.value,
                        playback = PlaybackUi(),
                        snackbar = SnackbarHostState(),
                        actions = actions,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        state.value = RecState.Idle
        var t = 0L
        fun shot() {
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            val top = Bitmap.createBitmap(bmp, 0, 0, bmp.width, minOf(bmp.height, bmp.height * 45 / 100))
            File(dir, "f%04d.png".format(t)).outputStream().use { top.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        while (t <= 1_400) {
            if (t == 48L) list.value = listOf(fresh) + old // the list reloads a moment after stop
            shot()
            val step = if (t < 480) 16L else 64L
            rule.mainClock.advanceTimeBy(step)
            t += step
        }
    }
}
