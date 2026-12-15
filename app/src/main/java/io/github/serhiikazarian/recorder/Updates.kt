package io.github.serhiikazarian.recorder

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.serhiikazarian.recorder.ui.UpdateUi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The update dialog's state, and the check and download behind it ([Updater]), in [scope]. Main thread only. */
class Updates(private val app: Application, private val scope: CoroutineScope) {
    /** What the update dialog shows; null when it is closed. */
    var update by mutableStateOf<UpdateUi?>(null)
        private set

    /** Downloaded and waiting for the screen to hand it to Android's installer. */
    var readyApk by mutableStateOf<File?>(null)
        private set

    private var updateJob: Job? = null

    fun check() {
        if (!Updater.ENABLED) return
        updateJob?.cancel()
        update = UpdateUi.Checking
        updateJob = scope.launch {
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

    fun download(release: Release) {
        updateJob?.cancel()
        update = UpdateUi.Downloading(release, 0f)
        updateJob = scope.launch {
            val file = try {
                Updater.download(app, release) { progress ->
                    // Called on the download thread; the dialog's state belongs to the main one.
                    scope.launch {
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

    fun close() {
        updateJob?.cancel()
        updateJob = null
        readyApk = null
        update = null
    }

    private companion object {
        const val TAG = "Updates"
    }
}
