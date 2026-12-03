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
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(private val app: Application) : AndroidViewModel(app) {

    /** Null until the first load finishes. */
    var recordings by mutableStateOf<List<Recording>?>(null)
        private set

    val player = Player(app)

    private var refreshJob: Job? = null
    private var overdubJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(debounce = true)
    }

    init {
        app.contentResolver.registerContentObserver(Recordings.observedUri, true, observer)
        // The backing stopped on its own: pause the new recording too, so the two stay in step.
        player.onBackingInterrupted = {
            Recorder.pause(app)
            Recorder.notify(app, R.string.overdub_interrupted)
        }
        viewModelScope.launch {
            // Only a recording starting or ending changes the list; pause and resume do not.
            Recorder.state
                .map { (it as? RecState.Active)?.uri }
                .distinctUntilChanged()
                .collect { writing ->
                    // The microphone and the speaker should not run at the same time, except on purpose:
                    // an overdub opens its own backing, whichever of the two hears the start first.
                    if (writing != null && overdubJob?.isActive != true) player.close()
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
                    break
                }
                if (recordings == null) recordings = emptyList()
                delay(2_000)
            }
        }
    }

    fun rename(recording: Recording, name: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.rename(app, recording.uri, name) }
            if (!ok) Recorder.notify(app, R.string.error_rename)
            refresh()
        }
    }

    fun trim(recording: Recording, startMs: Long, endMs: Long) {
        // The file is about to be rewritten under the player.
        if (recording.id == player.currentId) player.stopListening()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.trim(app, recording.uri, startMs, endMs) }
            if (!ok) Recorder.notify(app, R.string.error_trim)
            refresh()
        }
    }

    /**
     * Starts a new recording with [recording] playing quietly underneath, until it stops.
     * The backing follows the recording's pauses; should it stop on its own, the recording pauses
     * (see init), and should this screen go away, the recording pauses with it.
     */
    fun overdub(recording: Recording) {
        // The list is hidden or locked while recording, so this is only a safeguard: a second tap
        // before the recording has started must not start a second backing.
        if (overdubJob?.isActive == true || Recorder.state.value is RecState.Active) return
        if (!Recorder.start(app)) return
        overdubJob = viewModelScope.launch {
            // The service starts recording at once, or gives up and says why.
            val started = withTimeoutOrNull(OVERDUB_START_TIMEOUT_MS) {
                Recorder.state.filterIsInstance<RecState.Active>().first()
            }
            if (started == null) {
                Recorder.notify(app, R.string.error_overdub)
                return@launch
            }
            player.overdub(recording)
            try {
                Recorder.state
                    .takeWhile { it is RecState.Active && it.uri == started.uri }
                    .map { (it as RecState.Active).paused }
                    .distinctUntilChanged()
                    .collect { paused -> if (paused) player.pause() else player.resume() }
            } finally {
                // Cancelled while the recording still runs: this screen is closing and the backing
                // with it, so the recording pauses rather than run on alone.
                val now = Recorder.state.value
                if (now is RecState.Active && now.uri == started.uri) Recorder.pause(app)
                player.close()
            }
        }
    }

    fun delete(recordings: List<Recording>) {
        if (recordings.any { it.id == player.currentId }) player.stopListening()
        viewModelScope.launch {
            // Each file is tried even if an earlier one fails; one message covers them all.
            val failed = withContext(Dispatchers.IO) {
                recordings.count { !Recordings.delete(app, it.uri) }
            }
            if (failed > 0) Recorder.notify(app, R.string.error_delete)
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
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val OVERDUB_START_TIMEOUT_MS = 5_000L
    }
}
