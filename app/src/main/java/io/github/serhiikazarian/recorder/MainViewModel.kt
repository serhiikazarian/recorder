package io.github.serhiikazarian.recorder

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
            Recorder.state.collect { state ->
                // The microphone and the speaker should not run at the same time.
                if (state is RecState.Active) player.close()
                refresh(debounce = false)
            }
        }
    }

    fun refresh(debounce: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (debounce) delay(200)
            val writing = (Recorder.state.value as? RecState.Active)?.uri
            _recordings.value = withContext(Dispatchers.IO) { Recordings.list(app, exclude = writing) }
        }
    }

    fun rename(recording: Recording, name: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.rename(app, recording.uri, name) }
            if (!ok) Recorder.notify(app, R.string.error_rename)
            refresh()
        }
    }

    fun delete(recording: Recording) {
        if (player.currentId == recording.id) player.close()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.delete(app, recording.uri) }
            if (!ok) Recorder.notify(app, R.string.error_delete)
            refresh()
        }
    }

    override fun onCleared() {
        app.contentResolver.unregisterContentObserver(observer)
        player.close()
    }
}
