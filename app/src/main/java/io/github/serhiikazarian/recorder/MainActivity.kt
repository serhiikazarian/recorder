package io.github.serhiikazarian.recorder

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.serhiikazarian.recorder.ui.BackgroundActions
import io.github.serhiikazarian.recorder.ui.BackgroundSetupDialog
import io.github.serhiikazarian.recorder.ui.MicPermissionDialog
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import io.github.serhiikazarian.recorder.ui.UpdateActions
import io.github.serhiikazarian.recorder.ui.UpdateDialog
import io.github.serhiikazarian.recorder.ui.UpdateUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var showPermissionDialog by mutableStateOf(false)
    private var showBackgroundSetup by mutableStateOf(false)
    private var backgroundStatus by mutableStateOf(BackgroundStatus())
    private var update by mutableStateOf<UpdateUi?>(null)
    private var updateJob: Job? = null
    /** Downloaded, waiting for the user to let Recorder install apps. */
    private var pendingApk: File? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            when {
                hasPermission(Manifest.permission.RECORD_AUDIO) -> Recorder.start(this)
                // Refused, and Android will not show its own prompt again: point to settings.
                result.containsKey(Manifest.permission.RECORD_AUDIO) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                    showPermissionDialog = true
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            RecorderTheme {
                val state by Recorder.state.collectAsStateWithLifecycle()
                // Not unwrapped here: the waveform and the progress bar read these themselves,
                // so their many updates per second do not recompose the whole screen.
                val levels = Recorder.levels.collectAsStateWithLifecycle()
                val recordings by viewModel.recordings.collectAsStateWithLifecycle()
                val player = viewModel.player
                val position = remember(player) { { player.positionMs } }
                val snackbar = remember { SnackbarHostState() }

                LaunchedEffect(Unit) {
                    // Only while visible: otherwise the service falls back to a toast.
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        Recorder.messages.collect { snackbar.showSnackbar(getString(it)) }
                    }
                }
                LaunchedEffect(player.playing) {
                    while (player.playing) {
                        player.tick()
                        delay(50)
                    }
                }

                val actions = remember {
                    RecorderActions(
                        record = ::record,
                        stop = { Recorder.stop(this) },
                        pause = { Recorder.pause(this) },
                        resume = { Recorder.resume(this) },
                        discard = { Recorder.discard(this) },
                        togglePlay = player::toggle,
                        seek = player::seekTo,
                        rename = viewModel::rename,
                        delete = viewModel::delete,
                        share = ::share,
                        openBackgroundSetup = { showBackgroundSetup = true },
                        checkForUpdates = ::checkForUpdates,
                    )
                }

                RecorderScreen(
                    state = state,
                    levels = { levels.value },
                    recordings = recordings,
                    playback = PlaybackUi(
                        id = player.currentId,
                        playing = player.playing,
                        positionMs = position,
                        durationMs = player.durationMs,
                    ),
                    snackbar = snackbar,
                    actions = actions,
                    background = backgroundStatus,
                )

                if (showBackgroundSetup) {
                    BackgroundSetupDialog(
                        status = backgroundStatus,
                        actions = remember {
                            BackgroundActions(
                                notifications = { BackgroundSetup.openNotificationSettings(this) },
                                pill = { BackgroundSetup.openPillSettings(this) },
                                battery = { BackgroundSetup.requestUnrestrictedBattery(this) },
                                appInfo = { BackgroundSetup.openAppInfo(this) },
                                done = {
                                    BackgroundSetup.confirm(this)
                                    backgroundStatus = BackgroundSetup.status(this)
                                    showBackgroundSetup = false
                                },
                                dismiss = { showBackgroundSetup = false },
                            )
                        },
                    )
                }

                update?.let { shown ->
                    UpdateDialog(
                        state = shown,
                        actions = remember {
                            UpdateActions(
                                update = ::downloadUpdate,
                                allowInstall = { Updater.openInstallPermission(this) },
                                cancel = ::closeUpdate,
                            )
                        },
                    )
                }

                if (showPermissionDialog) {
                    MicPermissionDialog(
                        onDismiss = { showPermissionDialog = false },
                        onOpenSettings = {
                            showPermissionDialog = false
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                ),
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.refresh()
    }

    override fun onResume() {
        super.onResume()
        // Back from a settings screen: show what changed.
        backgroundStatus = BackgroundSetup.status(this)
        // Back from allowing Recorder to install apps: carry on with the update.
        val apk = pendingApk
        if (apk != null && Updater.canInstall(this)) {
            pendingApk = null
            installUpdate(apk)
        }
    }

    private fun checkForUpdates() {
        updateJob?.cancel()
        update = UpdateUi.Checking
        updateJob = lifecycleScope.launch {
            val installed = Updater.installedVersion(this@MainActivity)
            update = try {
                val release = Updater.check(this@MainActivity)
                if (release != null) UpdateUi.Available(release, installed) else UpdateUi.UpToDate(installed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                UpdateUi.Failed(R.string.update_check_failed)
            }
        }
    }

    private fun downloadUpdate(release: Release) {
        updateJob?.cancel()
        update = UpdateUi.Downloading(release, 0f)
        updateJob = lifecycleScope.launch {
            val file = try {
                Updater.download(this@MainActivity, release) { progress ->
                    runOnUiThread {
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
            if (Updater.canInstall(this@MainActivity)) {
                installUpdate(file)
            } else {
                pendingApk = file
                update = UpdateUi.NeedsPermission(release)
            }
        }
    }

    private fun installUpdate(file: File) {
        update = if (Updater.install(this, file)) null else UpdateUi.Failed(R.string.update_install_failed)
    }

    private fun closeUpdate() {
        updateJob?.cancel()
        updateJob = null
        pendingApk = null
        update = null
    }

    /** The launcher shortcut and the widget (when permission is missing) arrive with ACTION_START. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Recorder.ACTION_START && Recorder.state.value is RecState.Idle) record()
    }

    private fun record() {
        val prefs = getPreferences(MODE_PRIVATE)
        val askNotifications = !hasPermission(Manifest.permission.POST_NOTIFICATIONS) &&
            !prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        val hasMic = hasPermission(Manifest.permission.RECORD_AUDIO)

        // Never keep the user waiting on a dialog when the microphone is already allowed.
        if (hasMic) Recorder.start(this)

        val missing = buildList {
            if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
            if (askNotifications) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            if (askNotifications) prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply()
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun share(recordings: List<Recording>) {
        val first = recordings.firstOrNull() ?: return
        val base = if (recordings.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, first.uri)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, recordings.mapTo(ArrayList()) { it.uri })
        }
        val send = base.apply {
            type = "audio/mp4"
            // The clip carries the read permission for every file to the app that receives them.
            clipData = ClipData.newRawUri(first.name, first.uri).also { clip ->
                recordings.drop(1).forEach { clip.addItem(ClipData.Item(it.uri)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, null))
    }

    private fun hasPermission(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        const val TAG = "MainActivity"
    }
}
