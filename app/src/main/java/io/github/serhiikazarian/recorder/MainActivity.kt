package io.github.serhiikazarian.recorder

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import androidx.lifecycle.lifecycleScope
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
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var showPermissionDialog by mutableStateOf(false)
    private var showBackgroundSetup by mutableStateOf(false)
    private var showMicrophone by mutableStateOf(false)
    private var backgroundStatus by mutableStateOf(BackgroundStatus())

    /**
     * The launcher shortcut asked to record: done once the screen is in front ([onResume]). From a cold start, earlier
     * than that, Android may still count the app as in the background and refuse the recording service.
     */
    private var recordWhenShown = false

    /** The time a timed recording asked for while the microphone prompt was up; null for a plain one. */
    private var pendingLimitMs: Long? = null

    /** Whether the recording asked for while the microphone prompt was up starts on sound. */
    private var pendingOnSound = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val limitMs = pendingLimitMs
            val onSound = pendingOnSound
            pendingLimitMs = null
            pendingOnSound = false
            when {
                // Only when this prompt was the one asking for the microphone: one asking only for
                // notifications comes after recording has already started (see record).
                result[Manifest.permission.RECORD_AUDIO] == true -> Recorder.start(this, limitMs, onSound)
                // Refused, and Android will not show its own prompt again: point to settings.
                result.containsKey(Manifest.permission.RECORD_AUDIO) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                    showPermissionDialog = true
            }
        }

    /** Android's prompt to change or delete recordings an earlier install made; the change waits in the view model. */
    private val promptLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            viewModel.answered(yes = result.resultCode == RESULT_OK)
        }

    /**
     * The setup's own asks: the microphone (with notifications, the first time) and the recordings an earlier install
     * made, whose row goes on to the Media management switch. One refused for good opens app info instead.
     */
    private val setupLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            backgroundStatus = BackgroundSetup.status(this)
            if (result[Recordings.readPermission] == true) {
                viewModel.refresh()
                BackgroundSetup.openMediaManagement(this)
            }
            if (result.any { (permission, ok) -> !ok && !shouldShowRequestPermissionRationale(permission) }) {
                BackgroundSetup.openAppInfo(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        BackgroundSetup.noteFirstStart(this)
        backgroundStatus = BackgroundSetup.status(this)
        if (savedInstanceState == null) {
            // The first start asks for everything at once, in the setup, so nothing asks later.
            showBackgroundSetup = !backgroundStatus.confirmed && !asksToRecord(intent)
            handleIntent(intent)
        } else {
            // Turning the phone recreates this screen; keep its dialogs open.
            showPermissionDialog = savedInstanceState.getBoolean(KEY_PERMISSION_DIALOG)
            showBackgroundSetup = savedInstanceState.getBoolean(KEY_BACKGROUND_SETUP)
            showMicrophone = savedInstanceState.getBoolean(KEY_MICROPHONE)
            pendingLimitMs = savedInstanceState.getLong(KEY_PENDING_LIMIT, 0).takeIf { it > 0 }
            pendingOnSound = savedInstanceState.getBoolean(KEY_PENDING_ON_SOUND)
        }

        setContent {
            RecorderTheme {
                MainScreen()
                Dialogs()
            }
        }
        askForStuckTrim()
    }

    /**
     * Trims that could not be finished ([Trims.stuckTrim]), tried again while the screen is in view: those on
     * recordings an earlier install made after Android's prompt to change them. With Media management allowed,
     * Android says yes itself.
     */
    private fun askForStuckTrim() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Trims.stuckTrim.filter { it.isNotEmpty() }.collect { ids ->
                    // Once the list is read: a screen gone meanwhile leaves them to be asked about when it is back.
                    val listed = viewModel.listed()
                    Trims.asked(ids)
                    // The app's own apart, tried again at once: a no to the prompt opens only those it asked about.
                    listed.filter { it.id in ids }.partition { it.owned }.toList()
                        .filter { it.isNotEmpty() }
                        .forEach { changing(it, Change(Change.What.FINISH_TRIM, it.map { recording -> recording.id })) }
                }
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
                    delay(PLAY_TICK_MS)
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
            recordOnSound = { record(onSound = true) },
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
            toggleBookmark = { changing(listOf(it), Change(Change.What.BOOKMARK, listOf(it.id))) },
            rename = { recording, name ->
                changing(listOf(recording), Change(Change.What.RENAME, listOf(recording.id), name = name))
            },
            copy = viewModel::copy,
            trim = { recording, startMs, endMs ->
                val change = Change(Change.What.TRIM, listOf(recording.id), startMs = startMs, endMs = endMs)
                changing(listOf(recording), change)
            },
            delete = { recordings -> changing(recordings, Change(Change.What.DELETE, recordings.map { it.id })) },
            share = ::share,
            openBackgroundSetup = { showBackgroundSetup = true },
            openMicrophone = { showMicrophone = true },
            checkForUpdates = viewModel.updates::check,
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
                            if (hasPermission(Recordings.readPermission)) {
                                BackgroundSetup.openMediaManagement(this)
                            } else {
                                setupLauncher.launch(arrayOf(Recordings.readPermission))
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
        val readyApk = viewModel.updates.readyApk
        LaunchedEffect(readyApk) { if (readyApk != null) installReadyUpdate() }

        viewModel.updates.update?.let { shown ->
            UpdateDialog(
                state = shown,
                actions = remember {
                    UpdateActions(
                        update = viewModel.updates::download,
                        allowInstall = { Updater.openInstallPermission(this) },
                        cancel = viewModel.updates::close,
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
        if (recordWhenShown) {
            recordWhenShown = false
            if (Recorder.state.value is RecState.Idle) record()
        }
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
        outState.putBoolean(KEY_PENDING_ON_SOUND, pendingOnSound)
    }

    /** Opens Android's installer on a downloaded update, once Recorder may install apps. */
    private fun installReadyUpdate() {
        val apk = viewModel.updates.readyApk ?: return
        if (!Updater.canInstall(this)) return // the dialog is asking for that
        viewModel.updates.installStarted(Updater.install(this, apk))
    }

    /**
     * The launcher shortcut and the widget (when permission is missing) arrive with ACTION_START. Used once: a screen
     * rebuilt from Recents, which brings the same intent back, does not record again.
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null || !asksToRecord(intent)) return
        intent.action = null
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!fromRecents) recordWhenShown = true
    }

    /**
     * Whether [intent] asks for a take: ACTION_START through the shortcut's own door ([Recorder.RECORD_SHORTCUT]),
     * which no other app may open. From anywhere else the screen only opens.
     */
    private fun asksToRecord(intent: Intent?) =
        intent?.action == Recorder.ACTION_START && intent.component?.className == Recorder.RECORD_SHORTCUT

    /**
     * Starts recording, asking for what it needs first; with [limitMs], a timed recording; [onSound], once a voice or
     * music is heard. One that must ask for the microphone first starts as asked once it is allowed.
     */
    private fun record(limitMs: Long? = null, onSound: Boolean = false) {
        // Never keep the user waiting on a dialog when the microphone is already allowed.
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            Recorder.start(this, limitMs, onSound)
        } else {
            pendingLimitMs = limitMs
            pendingOnSound = onSound
        }
        val missing = recordingPermissions()
        if (missing.isNotEmpty()) permissionLauncher.launch(missing)
    }

    /**
     * What recording still needs asked for: the microphone, and notifications the first time only, from Android 13:
     * before it, they need no asking.
     */
    private fun recordingPermissions(): Array<String> {
        val prefs = getPreferences(MODE_PRIVATE)
        val askNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS) &&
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

    /** Carries out [change] on [chosen], after Android's prompt where one is needed ([MainViewModel.change]). */
    private fun changing(chosen: List<Recording>, change: Change) {
        val prompt = viewModel.change(change, chosen) ?: return
        promptLauncher.launch(IntentSenderRequest.Builder(prompt).build())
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

    private fun hasPermission(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** How often the playing recording's place is read while the screen is in view. */
        const val PLAY_TICK_MS = 50L

        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        const val KEY_PERMISSION_DIALOG = "permission_dialog"
        const val KEY_BACKGROUND_SETUP = "background_setup"
        const val KEY_MICROPHONE = "microphone"
        const val KEY_PENDING_LIMIT = "pending_limit"
        const val KEY_PENDING_ON_SOUND = "pending_on_sound"
    }
}
