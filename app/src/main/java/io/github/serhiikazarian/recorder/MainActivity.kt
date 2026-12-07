package io.github.serhiikazarian.recorder

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.serhiikazarian.recorder.ui.BackgroundActions
import io.github.serhiikazarian.recorder.ui.BackgroundSetupDialog
import io.github.serhiikazarian.recorder.ui.MicPermissionDialog
import io.github.serhiikazarian.recorder.ui.MicrophoneSettings
import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.RecorderActions
import io.github.serhiikazarian.recorder.ui.RecorderScreen
import io.github.serhiikazarian.recorder.ui.RecorderTheme
import io.github.serhiikazarian.recorder.ui.UpdateActions
import io.github.serhiikazarian.recorder.ui.UpdateDialog
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var showPermissionDialog by mutableStateOf(false)
    private var showBackgroundSetup by mutableStateOf(false)
    private var showMicrophone by mutableStateOf(false)
    private var backgroundStatus by mutableStateOf(BackgroundStatus())

    /** The time a timed recording asked for while the microphone prompt was up; null for a plain one. */
    private var pendingLimitMs: Long? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val limitMs = pendingLimitMs
            pendingLimitMs = null
            when {
                // Only when this prompt was the one asking for the microphone: one asking only for
                // notifications comes after recording has already started (see record).
                result[Manifest.permission.RECORD_AUDIO] == true -> Recorder.start(this, limitMs)
                // Refused, and Android will not show its own prompt again: point to settings.
                result.containsKey(Manifest.permission.RECORD_AUDIO) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                    showPermissionDialog = true
            }
        }

    /** What waits on Android's prompt to change or delete recordings an earlier install made. */
    private var afterPrompt: (() -> Unit)? = null

    private val promptLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val then = afterPrompt
            afterPrompt = null
            if (result.resultCode == RESULT_OK) then?.invoke()
        }

    /**
     * The setup's own asks: the microphone (with notifications, the first time) and the recordings an earlier install
     * made, whose row goes on to the Media management switch. One refused for good opens app info instead.
     */
    private val setupLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            backgroundStatus = BackgroundSetup.status(this)
            if (result[Recordings.readPermission] == true) viewModel.refresh()
            val earlier = Recordings.readPermission in result || Manifest.permission.ACCESS_MEDIA_LOCATION in result
            if (earlier && hasPermission(Recordings.readPermission) && !MediaStore.canManageMedia(this)) {
                BackgroundSetup.openMediaManagement(this)
            }
            // Media location is asked once only: a phone may refuse it for good, and nothing then needs fixing.
            val refused = result.filter { (permission, ok) ->
                !ok && permission != Manifest.permission.ACCESS_MEDIA_LOCATION &&
                    !shouldShowRequestPermissionRationale(permission)
            }
            if (refused.isNotEmpty()) BackgroundSetup.openAppInfo(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        BackgroundSetup.noteFirstStart(this)
        backgroundStatus = BackgroundSetup.status(this)
        if (savedInstanceState == null) {
            // The first start asks for everything at once, in the setup, so nothing asks later.
            showBackgroundSetup = !backgroundStatus.confirmed && intent?.action != Recorder.ACTION_START
            handleIntent(intent)
        } else {
            // Turning the phone recreates this screen; keep its dialogs open.
            showPermissionDialog = savedInstanceState.getBoolean(KEY_PERMISSION_DIALOG)
            showBackgroundSetup = savedInstanceState.getBoolean(KEY_BACKGROUND_SETUP)
            showMicrophone = savedInstanceState.getBoolean(KEY_MICROPHONE)
            pendingLimitMs = savedInstanceState.getLong(KEY_PENDING_LIMIT, 0).takeIf { it > 0 }
        }

        setContent {
            RecorderTheme {
                MainScreen()
                Dialogs()
            }
        }
    }

    @Composable
    private fun MainScreen() {
        val state by Recorder.state.collectAsStateWithLifecycle()
        // Not unwrapped here: the waveform reads these itself, so their many updates
        // per second do not recompose the whole screen.
        val levels = Recorder.levels.collectAsStateWithLifecycle()
        // Read only by the card that is coming down, so the writing going on does not recompose the screen.
        val saving = Recordings.saving.collectAsStateWithLifecycle()
        val player = viewModel.player
        val position = remember(player) { { player.positionMs } }
        val snackbar = remember { SnackbarHostState() }

        LaunchedEffect(Unit) {
            // Only while visible: otherwise the service falls back to a toast.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Recorder.messages.collect { snackbar.showSnackbar(getString(it)) }
            }
        }
        // The position is for the seek bar, so it is read only while playing and in view.
        LaunchedEffect(player.playing) {
            if (!player.playing) return@LaunchedEffect
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    player.tick()
                    delay(50)
                }
            }
        }

        RecorderScreen(
            state = state,
            levels = { levels.value },
            recordings = viewModel.recordings,
            playback = PlaybackUi(
                id = player.currentId,
                playing = player.playing,
                positionMs = position,
                durationMs = player.durationMs,
                looped = player.looped,
                overdubId = (state as? RecState.Active)?.backingId,
                overdubMs = { (state as? RecState.Active)?.elapsedMs() ?: 0L },
                speed = player.speed,
            ),
            snackbar = snackbar,
            actions = remember { recorderActions() },
            background = backgroundStatus,
            saving = { id -> id in saving.value },
            ahead = { viewModel.listedAhead },
        )
    }

    private fun recorderActions(): RecorderActions {
        val player = viewModel.player
        return RecorderActions(
            record = { record() },
            recordFor = ::record,
            stop = { Recorder.stop(this) },
            pause = { Recorder.pause(this) },
            resume = { Recorder.resume(this) },
            discard = { Recorder.discard(this) },
            togglePlay = { if (viewModel.usable(it)) player.toggle(it) },
            playFrom = { recording, ms -> if (viewModel.usable(recording)) player.playFrom(recording, ms) },
            seek = player::seekTo,
            hold = player::hold,
            scrub = viewModel::scrub,
            stopAt = player::stopAt,
            cycleSpeed = player::cycleSpeed,
            toggleLoop = player::toggleLoop,
            overdub = ::overdub,
            closePlayer = player::close,
            toggleBookmark = { recording -> changing(listOf(recording)) { viewModel.toggleBookmark(recording) } },
            rename = { recording, name -> changing(listOf(recording)) { viewModel.rename(recording, name) } },
            copy = viewModel::copy,
            trim = { recording, startMs, endMs ->
                changing(listOf(recording)) { viewModel.trim(recording, startMs, endMs) }
            },
            // Android itself deletes those an earlier install made: the app's own delete can leave their files.
            delete = { recordings ->
                asking(recordings.filterNot { it.owned }, Recordings::deleteRequest) { viewModel.delete(recordings) }
            },
            share = ::share,
            openBackgroundSetup = { showBackgroundSetup = true },
            openMicrophone = { showMicrophone = true },
            checkForUpdates = viewModel::checkForUpdates,
            shareLog = ::shareLog,
            countdownTick = viewModel::countdownTick,
        )
    }

    /** Whichever of the background setup, the update and the microphone dialogs is open. */
    @Composable
    private fun Dialogs() {
        if (showBackgroundSetup) {
            BackgroundSetupDialog(
                status = backgroundStatus,
                actions = remember {
                    BackgroundActions(
                        microphone = { recordingPermissions().let { if (it.isNotEmpty()) setupLauncher.launch(it) } },
                        earlier = {
                            val asks = BackgroundSetup.earlierAsks(this)
                            if (asks.isEmpty()) {
                                BackgroundSetup.openMediaManagement(this)
                            } else {
                                setupLauncher.launch(asks)
                            }
                        },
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

        if (showMicrophone) MicrophoneSettings(onDismiss = { showMicrophone = false })

        // A downloaded update goes to the installer as soon as it is ready.
        val readyApk = viewModel.readyApk
        LaunchedEffect(readyApk) { if (readyApk != null) installReadyUpdate() }

        viewModel.update?.let { shown ->
            UpdateDialog(
                state = shown,
                actions = remember {
                    UpdateActions(
                        update = viewModel::downloadUpdate,
                        allowInstall = { Updater.openInstallPermission(this) },
                        cancel = viewModel::closeUpdate,
                    )
                },
            )
        }

        if (showPermissionDialog) {
            MicPermissionDialog(
                onDismiss = { showPermissionDialog = false },
                onOpenSettings = {
                    showPermissionDialog = false
                    BackgroundSetup.openAppInfo(this)
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.cameIntoView()
    }

    override fun onStop() {
        viewModel.wentOutOfView()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Back from a settings screen: show what changed.
        backgroundStatus = BackgroundSetup.status(this)
        // Back from allowing Recorder to install apps: carry on with the update.
        installReadyUpdate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PERMISSION_DIALOG, showPermissionDialog)
        outState.putBoolean(KEY_BACKGROUND_SETUP, showBackgroundSetup)
        outState.putBoolean(KEY_MICROPHONE, showMicrophone)
        pendingLimitMs?.let { outState.putLong(KEY_PENDING_LIMIT, it) }
    }

    /** Opens Android's installer on a downloaded update, once Recorder may install apps. */
    private fun installReadyUpdate() {
        val apk = viewModel.readyApk ?: return
        if (!Updater.canInstall(this)) return // the dialog is asking for that
        viewModel.installStarted(Updater.install(this, apk))
    }

    /** The launcher shortcut and the widget (when permission is missing) arrive with ACTION_START. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Recorder.ACTION_START && Recorder.state.value is RecState.Idle) record()
    }

    /** Starts recording, asking for what it needs first; with [limitMs], a timed recording. */
    private fun record(limitMs: Long? = null) {
        // Never keep the user waiting on a dialog when the microphone is already allowed.
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) Recorder.start(this, limitMs) else pendingLimitMs = limitMs
        val missing = recordingPermissions()
        if (missing.isNotEmpty()) permissionLauncher.launch(missing)
    }

    /** What recording still needs asked for: the microphone, and notifications the first time only. */
    private fun recordingPermissions(): Array<String> {
        val prefs = getPreferences(MODE_PRIVATE)
        val askNotifications = !hasPermission(Manifest.permission.POST_NOTIFICATIONS) &&
            !prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        if (askNotifications) prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply()
        return listOfNotNull(
            Manifest.permission.RECORD_AUDIO.takeUnless(::hasPermission),
            Manifest.permission.POST_NOTIFICATIONS.takeIf { askNotifications },
        ).toTypedArray()
    }

    /** Needs the microphone already allowed; the record button is where it is asked for. */
    private fun overdub(recording: Recording) {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            viewModel.overdub(recording)
        } else {
            Recorder.notify(this, R.string.error_no_mic)
        }
    }

    /** Runs [change] on [recordings], once Android's prompt has allowed it for any an earlier install made. */
    private fun changing(recordings: List<Recording>, change: () -> Unit) {
        val locked = Recordings.locked(recordings)
        asking(locked, Recordings::writeRequest) {
            Recordings.allow(locked)
            change()
        }
    }

    /**
     * Runs [then] at once when [recordings] is empty, else after the user says yes to Android's [prompt] for them.
     * With Media management allowed in the setup, Android says yes itself, without showing the prompt.
     */
    private fun asking(
        recordings: List<Recording>,
        prompt: (Context, List<Recording>) -> IntentSender,
        then: () -> Unit,
    ) {
        if (recordings.isEmpty()) return then()
        afterPrompt = then
        promptLauncher.launch(IntentSenderRequest.Builder(prompt(this, recordings)).build())
    }

    private fun share(recordings: List<Recording>) {
        if (!recordings.all(viewModel::usable)) return
        val first = recordings.firstOrNull() ?: return
        val base = if (recordings.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, first.uri)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, recordings.mapTo(ArrayList()) { it.uri })
        }
        val send = base.apply {
            type = Recordings.shareType(recordings)
            // The clip carries the read permission for every file to the app that receives them.
            clipData = ClipData.newRawUri(first.name, first.uri).also { clip ->
                recordings.drop(1).forEach { clip.addItem(ClipData.Item(it.uri)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, null))
    }

    /** ⋮ > Error log: what the app has logged ([Log]), as text, to whichever app the user picks. */
    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Log.kept())
        startActivity(Intent.createChooser(send, null))
    }

    private fun hasPermission(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        const val KEY_PERMISSION_DIALOG = "permission_dialog"
        const val KEY_BACKGROUND_SETUP = "background_setup"
        const val KEY_MICROPHONE = "microphone"
        const val KEY_PENDING_LIMIT = "pending_limit"
    }
}
