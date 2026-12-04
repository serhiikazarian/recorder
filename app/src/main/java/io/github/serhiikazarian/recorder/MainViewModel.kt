package io.github.serhiikazarian.recorder

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.serhiikazarian.recorder.ui.UpdateUi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(private val app: Application) : AndroidViewModel(app) {

    /** Null until the first load finishes. */
    var recordings by mutableStateOf<List<Recording>?>(null)
        private set

    val player = Player(app)
    private val sounds = Sounds(app)

    private var refreshJob: Job? = null
    private var preloadJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(debounce = true)
    }

    init {
        app.contentResolver.registerContentObserver(Recordings.collection, true, observer)
        viewModelScope.launch {
            // Only a recording starting or ending changes the list; pause and resume do not.
            Recorder.state
                .map { (it as? RecState.Active)?.uri }
                .distinctUntilChanged()
                .collect { writing ->
                    // The microphone and the speaker should not run at the same time; an overdub's
                    // backing is the service's own.
                    if (writing != null) player.close()
                    refresh(debounce = false)
                }
        }
    }

    fun refresh(debounce: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (debounce) delay(200)
            // Shared storage can be briefly unavailable (just after boot, while the system's
            // media service restarts). Keep what is on screen and try again shortly.
            while (true) {
                val writing = (Recorder.state.value as? RecState.Active)?.uri
                val loaded = withContext(Dispatchers.IO) {
                    try {
                        Recordings.list(app, exclude = writing)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Could not list recordings", e)
                        null
                    }
                }
                if (loaded != null) {
                    recordings = loaded
                    preloadWaveforms()
                    break
                }
                if (recordings == null) recordings = emptyList()
                delay(2_000)
            }
        }
    }

    /**
     * Prepares the Trim window's waveforms quietly, a moment after the list has loaded, so Trim
     * rarely has to wait for one. One pass at a time; a pass picks up recordings that arrive meanwhile.
     */
    private fun preloadWaveforms() {
        if (preloadJob?.isActive == true) return
        preloadJob = viewModelScope.launch {
            delay(PRELOAD_DELAY_MS)
            Waveforms.preload(app) { recordings.orEmpty() }
        }
    }

    fun rename(recording: Recording, name: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.rename(app, recording.uri, name) }
            if (!ok) Recorder.notify(app, R.string.error_rename)
            refresh()
        }
    }

    /** Bookmarks a recording or takes the bookmark off; the list shows it at once, before the file is marked. */
    fun toggleBookmark(recording: Recording) {
        val on = !recording.bookmarked
        refreshJob?.cancel() // A list loaded before the change must not bring the old mark back.
        recordings = recordings?.map { if (it.id == recording.id) it.copy(bookmarked = on) else it }
        if (on) sounds.ding()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.bookmark(app, recording.uri, on) }
            if (!ok) Recorder.notify(app, R.string.error_bookmark)
            refresh()
        }
    }

    fun copy(recording: Recording) {
        viewModelScope.launch {
            val name = app.getString(R.string.copy_name, recording.name)
            val ok = withContext(Dispatchers.IO) { Recordings.copy(app, recording.uri, name) }
            if (!ok) Recorder.notify(app, R.string.error_copy)
            refresh()
        }
    }

    fun trim(recording: Recording, startMs: Long, endMs: Long) {
        // The file is about to be rewritten under the player.
        if (recording.id == player.currentId) player.close()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                // Its sound changes, so its waveform goes, before and after, in case one is being read.
                Waveforms.forget(app, recording.id)
                Recordings.trim(app, recording.uri, startMs, endMs).also { Waveforms.forget(app, recording.id) }
            }
            if (ok) Markers.trimmed(app, recording.id, startMs, endMs) else Recorder.notify(app, R.string.error_trim)
            refresh()
        }
    }

    /**
     * Starts a new recording with [recording] playing quietly underneath. The recording service
     * plays it, so the two carry on together when the app is left, and pause and end together.
     */
    fun overdub(recording: Recording) {
        // The list is hidden or locked while recording, so this is only a safeguard.
        if (Recorder.state.value is RecState.Active) return
        Recorder.overdub(app, recording, loop = recording.id in player.looped)
    }

    /** A drag on [recording]'s seek bar, at [ms]: playback holds while a fake scrub sound follows the finger. */
    fun scrub(recording: Recording, ms: Long) {
        player.hold()
        val fraction = ms.toFloat() / recording.durationMs.coerceAtLeast(1)
        val peaks = Waveforms.inMemory(recording)
        val loudness = peaks?.getOrNull((fraction * peaks.size).toInt().coerceAtMost(peaks.lastIndex))
        sounds.scrub(fraction, loudness ?: 1f)
    }

    /** Each number of the countdown before recording clicks. */
    fun countdownTick() = sounds.click()

    fun delete(recordings: List<Recording>) {
        if (recordings.any { it.id == player.currentId }) player.close()
        viewModelScope.launch {
            // Each file is tried even if an earlier one fails; one message covers them all.
            val failed = withContext(Dispatchers.IO) {
                recordings.count { !Recordings.delete(app, it.uri) }
            }
            if (failed > 0) Recorder.notify(app, R.string.error_delete)
            // In time with the rows leaving, which they do on the refresh below.
            if (failed < recordings.size) sounds.whoosh()
            refresh()
        }
    }

    /*
     * Updates live here rather than in the activity, so turning the phone or switching
     * dark mode does not cancel a download or close the dialog.
     */

    /** What the update dialog shows; null when it is closed. */
    var update by mutableStateOf<UpdateUi?>(null)
        private set

    /** Downloaded and waiting for the screen to hand it to Android's installer. */
    var readyApk by mutableStateOf<File?>(null)
        private set

    private var updateJob: Job? = null

    fun checkForUpdates() {
        updateJob?.cancel()
        update = UpdateUi.Checking
        updateJob = viewModelScope.launch {
            val installed = Updater.installedVersion(app)
            update = try {
                val release = Updater.check(app)
                if (release != null) UpdateUi.Available(release, installed) else UpdateUi.UpToDate(installed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                UpdateUi.Failed(R.string.update_check_failed)
            }
        }
    }

    fun downloadUpdate(release: Release) {
        updateJob?.cancel()
        update = UpdateUi.Downloading(release, 0f)
        updateJob = viewModelScope.launch {
            val file = try {
                Updater.download(app, release) { progress ->
                    // Called on the download thread; the dialog's state belongs to the main one.
                    viewModelScope.launch {
                        if (update is UpdateUi.Downloading) update = UpdateUi.Downloading(release, progress)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed", e)
                update = UpdateUi.Failed(R.string.update_download_failed)
                return@launch
            }
            readyApk = file
            // Until Recorder may install apps, the dialog asks for that; the screen installs
            // as soon as it comes back allowed.
            update =
                if (Updater.canInstall(app)) UpdateUi.Downloading(release, 1f) else UpdateUi.NeedsPermission(release)
        }
    }

    /** The screen opened the installer on [readyApk], or failed to. */
    fun installStarted(ok: Boolean) {
        readyApk = null
        update = if (ok) null else UpdateUi.Failed(R.string.update_install_failed)
    }

    fun closeUpdate() {
        updateJob?.cancel()
        updateJob = null
        readyApk = null
        update = null
    }

    override fun onCleared() {
        app.contentResolver.unregisterContentObserver(observer)
        player.close()
        sounds.release()
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val PRELOAD_DELAY_MS = 1_500L
    }
}
