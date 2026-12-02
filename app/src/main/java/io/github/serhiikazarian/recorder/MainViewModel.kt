package io.github.serhiikazarian.recorder

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(private val app: Application) : AndroidViewModel(app) {

    /** Null until the first load finishes. */
    val recordings: StateFlow<List<Recording>?> get() = _recordings
    private val _recordings = MutableStateFlow<List<Recording>?>(null)

    val player = Player(app)

    private var refreshJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(debounce = true)
    }

    init {
        app.contentResolver.registerContentObserver(Recordings.observedUri, true, observer)
        viewModelScope.launch {
            // Only a recording starting or ending changes the list; pause and resume do not.
            Recorder.state
                .map { (it as? RecState.Active)?.uri }
                .distinctUntilChanged()
                .collect { writing ->
                    // The microphone and the speaker should not run at the same time.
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
                        Log.w("MainViewModel", "Could not list recordings", e)
                        null
                    }
                }
                if (loaded != null) {
                    _recordings.value = loaded
                    break
                }
                if (_recordings.value == null) _recordings.value = emptyList()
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

    fun delete(recordings: List<Recording>) {
        if (recordings.any { it.id == player.currentId }) player.close()
        viewModelScope.launch {
            // Each file is tried even if an earlier one fails; one message covers them all.
            val failed = withContext(Dispatchers.IO) {
                recordings.count { !Recordings.delete(app, it.uri) }
            }
            if (failed > 0) Recorder.notify(app, R.string.error_delete)
            refresh()
        }
    }

    override fun onCleared() {
        app.contentResolver.unregisterContentObserver(observer)
        player.close()
    }
}
