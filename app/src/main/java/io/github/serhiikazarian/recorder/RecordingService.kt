package io.github.serhiikazarian.recorder

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.AudioRecordingMonitor
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the microphone. Runs as a foreground service so a recording keeps going
 * with the screen off or the app swiped away.
 */
class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** What an overdub plays underneath; null for a plain recording, or once it has gone. */
    private var backing: BackingTrack? = null
    private var output: ParcelFileDescriptor? = null

    /** The recorder of a WAV take ([AudioInput.wav]) or of an overdub's voice; null for an .m4a one ([recorder]). */
    private var wavTake: WavTake? = null

    /** Waits for the voice's and the backing's clocks after each start, for the mix ([anchorBacking]). */
    private var anchoring: Job? = null

    /** The overdub whose speaker volume is noted ([noteVolume]), and the volume last noted; null while none is. */
    private var volumeFor: Uri? = null
    private var volumeDb = Float.NaN

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            volumeFor?.let(::noteVolume)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var jobs: Job? = null

    /** The shutdown and unlock receivers and the call watch are registered: from [watch] until [finish]. */
    private var watching = false

    /** Stopped recordings still being written out; the service stays until there are none (see [save]). */
    private var saving = 0

    /** The newest command; stopping with it lets a command that arrived meanwhile still run. */
    private var lastStartId = 0

    /** The phone is powering off: close the file properly while we still can. */
    private val shutdownReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finish(Finish.KEEP)
        }
    }

    /**
     * The phone is unlocked: the notification is posted again, so the pill ColorOS draws anew after the lock screen
     * shows the take as it is and answers its taps, rather than what it kept from before the lock.
     */
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            publish()
        }
    }

    /** A call, by phone or over the internet, takes the microphone: the take pauses (see [pauseForCall]). */
    private val callWatch = AudioManager.OnModeChangedListener { mode -> pauseForCall(mode) }

    /** The call rules of the take ([pauseForCall]). */
    private val calls = CallPause()

    /** When the take was last paused, on the [SystemClock.elapsedRealtime] clock ([watchLimit]). */
    private var pausedAt = 0L

    /** Whether Android has given the microphone to another app and this take hears silence (see [silenceWatch]). */
    private var silenced = false

    /** The recorder [silenceWatch] is registered with, until [releaseRecorder]. */
    private var watched: AudioRecordingMonitor? = null

    /**
     * Another app (the camera filming, a voice assistant, another recorder) took the microphone, and Android silences
     * this take without an error: the user is told once, so they can stop it or close the other app. A call is not
     * said: it pauses the take ([pauseForCall]).
     */
    private val silenceWatch = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val now = configs.any { it.isClientSilenced }
            val active = state.value as? RecState.Active
            if (now && !silenced && active?.paused == false && !inCall(audio().mode)) {
                Recorder.warn(this@RecordingService, R.string.mic_taken)
            }
            silenced = now
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            Recorder.ACTION_START -> startTimed(intent)
            Recorder.ACTION_STOP -> finish(Finish.KEEP)
            Recorder.ACTION_DISCARD -> finish(Finish.DISCARD)
            Recorder.ACTION_PAUSE -> pause()
            Recorder.ACTION_RESUME -> resume()
        }
        letGo()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // First, so the take below is saved with no notification posted: one posted now would outlive the service.
        scope.cancel()
        // Normally already idle; this covers the system tearing the service down.
        finish(Finish.KEEP)
        releaseCpu()
        super.onDestroy()
    }

    /** Starts recording, with [overdub] playing underneath if given, to stop by itself at [limitMs]. */
    private fun start(overdub: Overdub?, limitMs: Long) {
        if (state.value is RecState.Active || !goForeground()) return
        var created: Uri? = null
        try {
            val music = AudioInput.music(this)
            val wavFile = AudioInput.wav(this)
            // An overdub records the voice alone, on the clean path, and mixes its backing in on Stop (Mixdown); a
            // Music mode take is recorded the same way and raised on Stop; into the file the WAV switch asks for.
            // Should the phone refuse, it records as any take does. Opened before the file, named for what it holds.
            val rate = overdub?.let { Mixdown.voiceRate(this, it.uri) } ?: WavTake.RATE
            val mixed = music || overdub != null
            val wav = if (wavFile || mixed) openWav(music = mixed, rate = rate) else null
            check(overdub == null || wav != null) { "No clean path for the overdub's voice: it would lose its backing" }
            // Asked for a WAV and refused one: the take is an .m4a, and the user is told so.
            if (wavFile && wav == null) Recorder.notify(this, R.string.wav_refused)
            wavTake = wav
            val mix = when {
                wav == null || !mixed -> null
                overdub != null -> MixNote(overdub.uri.toString(), loop = overdub.loop, wav = wavFile)
                else -> MixNote.music(wavFile)
            }
            val clean = music || mix != null
            val (uri, name) = Recordings.create(this, wav = wavFile && wav != null)
            created = uri
            // From here on, should the process die before finish(), the next start deals with the file.
            // Without that note on disk, a file cut off now could never be found again: do not record.
            check(Takes.rememberInProgress(this, uri)) { "Could not note the new recording" }
            if (overdub != null) Recordings.markOverdub(this, uri)
            // Without its note, the voice could not be told from a WAV take: do not record.
            mix?.let { Mixdown.begin(this, uri, it) }
            // Opened before the recorder, so the two start together.
            backing = overdub?.let { BackingTrack(this, it.uri, it.loop, ::backingInterrupted) }
            mix?.takeUnless { it.alone }?.let { note ->
                watchVolume(uri)
                // The backing is decoded while the take records, so Stop finds it ready.
                appScope.launch { Mixdown.prepare(applicationContext, uri, note) }
            }
            // On the clean path the start is silent: a buzz would be heard at the top of the take.
            if (!clean) vibrate()
            startTake(wav, uri, music)
            // Its file is written while it records, so Stop has little left to write; an overdub's mix only on Stop.
            SaveAhead.start(this, uri)
            silenced = false
            calls.resumed()
            watched = (recorder ?: wav?.monitor)?.also { it.registerAudioRecordingCallback(mainExecutor, silenceWatch) }
            check(backing?.play() != false) { "Android would not give the backing track the sound" }
            anchorBacking(uri)
            mutableLevels.value = FloatArray(0)
            mutableState.value = RecState.Active(
                uri = uri,
                name = name,
                accumulatedMs = 0,
                resumedAt = SystemClock.elapsedRealtime(),
                backingId = overdub?.id,
                limitMs = limitMs,
                music = clean,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            startFailed(created, overdub = overdub != null)
            return
        }
        watch()
    }

    /** Undoes a [start] that failed, with its file [created] if it got that far, and says so. */
    private fun startFailed(created: Uri?, overdub: Boolean) {
        releaseBacking()
        releaseRecorder()
        created?.let { Takes.discard(this, it) }
        Recorder.notify(this, if (overdub) R.string.error_overdub else R.string.error_start)
        // The take before, still being saved, keeps the notification: said again, as this one does not record.
        if (saving > 0) showSaving()
    }

    /** [start], timed: its file work is on the main thread on purpose, and a slow one shows in the error log. */
    private fun startTimed(intent: Intent) {
        val began = SystemClock.elapsedRealtime()
        start(intent.overdub(), intent.limitMs())
        val took = SystemClock.elapsedRealtime() - began
        if (took > SLOW_START_MS) Log.w(TAG, "Record took $took ms")
        if (intent.getBooleanExtra(Recorder.EXTRA_ON_SOUND, false)) listen()
    }

    /**
     * Holds the take just started at Listening until a voice or music comes ([awaitSound]); from then on its time
     * runs from half a second before it, the part before is cut once saved ([save]). Nothing in [LISTEN_MS], and it
     * is dropped, said. Ends with the take's other jobs.
     */
    private fun listen() {
        val active = state.value as? RecState.Active ?: return
        val take = jobs ?: return
        mutableState.value = active.copy(listening = true)
        scope.launch(take) {
            val at = withTimeoutOrNull(LISTEN_MS) { awaitSound(applicationContext, music = active.music) }
            val now = state.value as? RecState.Active ?: return@launch
            if (at == null) {
                Recorder.warn(this@RecordingService, R.string.nothing_heard)
                return@launch finish(Finish.DISCARD)
            }
            val head = now.elapsedMs(at)
            mutableState.value = now.copy(accumulatedMs = now.accumulatedMs - head, headMs = head, listening = false)
            publish()
        }
    }

    /**
     * Puts the service in the foreground for the microphone; false, with the user told, when it may not, or when a
     * take could not be saved for want of room.
     */
    private fun goForeground(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // Microphone access was taken away after the widget was drawn. The widget's
            // next tap opens the app, where it can be asked for again. A take still being saved keeps the foreground.
            if (saving == 0) settleForeground()
            RecorderWidget.updateAll(this)
            Recorder.notify(this, R.string.error_no_mic)
            return false
        }
        if (inCall(audio().mode)) {
            // Android gives a take silence for as long as a call lasts: said, rather than recorded. A take still
            // being saved keeps the service in the foreground, and its notification.
            if (saving == 0) settleForeground()
            Recorder.notify(this, R.string.error_in_call)
            return false
        }
        if (freeBytes() < MIN_FREE_BYTES) {
            // The take would stop at the first storage check ([watchStorage]): said before it begins.
            if (saving == 0) settleForeground()
            Recorder.notify(this, R.string.error_no_room)
            return false
        }
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(paused = false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: RuntimeException) {
            Log.e(TAG, "Not allowed to start the microphone service", e)
            if (saving == 0) settleForeground()
            Recorder.notify(this, R.string.error_start)
            return false
        }
        return true
    }

    /**
     * Looks after a recording that has just started: keeps the CPU awake, closes the file properly if
     * the phone powers off, pauses for a call, feeds the on-screen waveform, stops before the disk fills
     * up, and shows it in the notification and the widget.
     */
    private fun watch() {
        holdCpu()
        ContextCompat.registerReceiver(
            this,
            shutdownReceiver,
            IntentFilter(Intent.ACTION_SHUTDOWN),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            IntentFilter(Intent.ACTION_USER_PRESENT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        audio().addOnModeChangedListener(mainExecutor, callWatch)
        watching = true
        jobs = scope.launch {
            launch { sampleLevels() }
            launch { watchStorage() }
            launch { watchLimit() }
        }
        publish()
    }

    /**
     * Opens and starts the recorder the best way the phone allows ([takeWays]): into a raw take ([Takes.rawFile])
     * before straight into the file, as before 2.03; in music mode, with as much of it as the phone takes. Neither
     * music mode nor the raw take may ever stop a recording from starting, and a refusal goes unsaid (2.38).
     */
    private fun startRecorder(uri: Uri, music: Boolean) {
        val raw = Takes.rawFile(this, uri)
        var lastError: Exception? = null
        for (way in takeWays(AudioInput.sources(this, music), music)) {
            try {
                // A raw take left behind, even an empty one, would be taken for this recording's sound.
                check(raw.delete() || !raw.exists()) { "Could not clear $raw" }
                openRecorder(raw.takeIf { way.rawTake }, uri, way)
                recorder!!.start()
                return
            } catch (e: Exception) {
                Log.w(TAG, "Refused: $way", e)
                lastError = e
                releaseRecorder()
            }
        }
        throw lastError ?: IllegalStateException("Recorder setup failed")
    }

    /** Starts recording [uri]: into a WAV raw take with [wav], else as [startRecorder] does. */
    private fun startTake(wav: WavTake?, uri: Uri, music: Boolean) {
        if (wav == null) return startRecorder(uri, music)
        // An error that arrives late never stops a take of its own.
        wav.start(
            Takes.wavFile(this, uri),
            onError = { if (wavTake === wav) stopUnexpectedly() },
            onRerouted = { if (wavTake === wav) Recorder.notify(this, R.string.mic_switched) },
        )
    }

    /**
     * The WAV recorder, if the phone gives one: from the best microphone path it allows ([AudioInput.sources]),
     * stereo first, then mono. Null when it refuses them all.
     */
    private fun openWav(music: Boolean, rate: Int): WavTake? {
        val device = AudioInput.chosenDevice(this)
        // An overdub's 44.1 kHz the phone refuses is asked again at its own 48 kHz: the mix converts the backing.
        for (tried in listOf(rate, WavTake.RATE).distinct()) {
            for (source in AudioInput.sources(this, music)) {
                for (channels in intArrayOf(2, 1)) {
                    try {
                        return WavTake.open(source, channels, device, tried)
                    } catch (e: Exception) {
                        Log.w(TAG, "WAV refused from source $source with $channels channel(s) at $tried Hz", e)
                    }
                }
            }
        }
        return null
    }

    /** Prepares a recorder for the recording [uri] set up [way], writing into [raw] or, without one, into the file. */
    private fun openRecorder(raw: File?, uri: Uri, way: TakeWay) {
        // Kept before it is set up, so a setup that throws is still released by the caller.
        val candidate = MediaRecorder(this)
        recorder = candidate
        candidate.apply {
            setAudioSource(way.source)
            writeTo(raw, uri)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(way.channels)
            setAudioSamplingRate(SAMPLE_RATE)
            setAudioEncodingBitRate(way.bitRatePerChannel * way.channels)
            AudioInput.chosenDevice(this@RecordingService)?.let { setPreferredDevice(it) }
            setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaRecorder error $what/$extra")
                stopUnexpectedly()
            }
            setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
                ) {
                    stopUnexpectedly()
                }
            }
            prepare()
        }
    }

    /**
     * Where the recorder writes. Into [raw]: frames one after another, each with its own length, so the take is
     * whole at every moment and survives the process dying (see Adts.kt). Without it, straight into the file
     * [uri], an .m4a that plays only once it has been stopped properly.
     */
    private fun MediaRecorder.writeTo(raw: File?, uri: Uri) {
        if (raw != null) {
            setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            setOutputFile(raw)
        } else {
            val fd = contentResolver.openFileDescriptor(uri, "rwt") ?: error("Cannot open $uri for writing")
            output = fd
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(fd.fileDescriptor)
        }
    }

    private fun pause() {
        val active = state.value as? RecState.Active ?: return
        if (active.paused) return
        try {
            recorder?.pause()
            wavTake?.pause()
        } catch (e: RuntimeException) {
            // A recorder that refuses is broken: the take is saved and ended, never left with a Pause doing nothing.
            Log.w(TAG, "pause failed", e)
            return stopUnexpectedly()
        }
        backing?.pause()
        anchoring?.cancel()
        pausedAt = SystemClock.elapsedRealtime()
        mutableState.value = active.copy(accumulatedMs = active.elapsedMs(), resumedAt = null)
        // Nothing is being captured, so the phone may sleep until Resume.
        releaseCpu()
        publish()
    }

    private fun resume() {
        val active = state.value as? RecState.Active ?: return
        if (!active.paused) return
        // The two go on together or not at all.
        if (backing?.play() == false) {
            Recorder.notify(this, R.string.overdub_interrupted)
            return
        }
        try {
            recorder?.resume()
            wavTake?.resume()
        } catch (e: RuntimeException) {
            // As for Pause: saved and ended, never left with a Resume that does nothing.
            Log.w(TAG, "resume failed", e)
            return stopUnexpectedly()
        }
        calls.resumed()
        // Resumed: "Дзвінок завершено. Продовжити запис?" is answered.
        Recorder.unwarn(this, R.string.call_ended_paused)
        holdCpu()
        anchorBacking(active.uri)
        mutableState.value = active.copy(resumedAt = SystemClock.elapsedRealtime())
        publish()
    }

    /**
     * The phone's sound [mode] changed. Once a call is under way (answered or made, by phone or over the internet)
     * the take pauses; once the call ends it stays paused and the user is told ([callEnded]). A ringing phone alone
     * does not pause it: the call may go unanswered.
     */
    private fun pauseForCall(mode: Int) {
        val active = state.value as? RecState.Active ?: return
        when (calls.modeChanged(inCall(mode), active.paused)) {
            CallPause.Step.PAUSE -> pause()
            CallPause.Step.ENDED -> callEnded()
            CallPause.Step.NONE -> Unit
        }
    }

    /**
     * The call that paused the take has ended: the phone buzzes twice and a notification that stays says the take
     * waits, paused, for Resume or Stop. It never resumes by itself: in a pocket it would record on unseen.
     */
    private fun callEnded() {
        vibrate(VibrationEffect.createWaveform(CALL_ENDED_BUZZ_MS, -1))
        Recorder.warn(this, R.string.call_ended_paused)
    }

    /**
     * Whether the phone's sound [mode] is a call under way, by phone or over the internet. Ringing is not, nor a call
     * being screened or carried on another device.
     */
    private fun inCall(mode: Int) = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

    private fun audio() = getSystemService(AudioManager::class.java)

    /**
     * Notes, for the mix, which moment of the backing the voice was recorded under in this run ([Anchor]), once the
     * microphone and the player can both tell when they heard what: so the backing is mixed in exactly where it was
     * heard, whatever the speaker's and the microphone's delays. Untold, the mix takes them as started together.
     */
    private fun anchorBacking(uri: Uri) {
        if (wavTake == null || backing == null) return
        anchoring?.cancel()
        anchoring = scope.launch {
            repeat(ANCHOR_TRIES) {
                delay(ANCHOR_WAIT_MS)
                val heard = wavTake?.heard() ?: return@repeat
                val backingUs = backing?.heardAt(heard.nanoTime) ?: return@repeat
                val anchor = Anchor(heard.from, heard.frame, backingUs)
                withContext(Dispatchers.IO) { Mixdown.note(applicationContext, uri, MixNote.anchorLine(anchor)) }
                return@launch
            }
        }
    }

    /** The backing stopped on its own: the recording pauses too, so the two stay in step. */
    private fun backingInterrupted() {
        pause()
        Recorder.notify(this, R.string.overdub_interrupted)
    }

    /** The recorder gave up on its own; the user is told whether anything could be saved. */
    private fun stopUnexpectedly() = finish(Finish.UNEXPECTED)

    /** How a recording is ended ([finish]). */
    private enum class Finish {
        /** Kept, at a tap of Stop or a set end. */
        KEEP,

        /** Removed. */
        DISCARD,

        /** Kept after the recorder gave up on its own: the user hears whether it could be saved. */
        UNEXPECTED,
    }

    /** Ends the recording [how] it says. Discarded, or if no sound was captured, the file is removed. */
    private fun finish(how: Finish) {
        val keep = how != Finish.DISCARD
        val active = state.value as? RecState.Active ?: return
        // Flip the state first so a re-entrant call (error listener, onDestroy) is a no-op.
        mutableState.value = RecState.Idle
        Recorder.unwarn(this, R.string.call_ended_paused)
        // The widget goes back to 00:00 first, before the file is finished, so it never
        // keeps ticking while the recorder is closed and the file is written.
        RecorderWidget.updateAll(this)
        jobs?.cancel()
        jobs = null
        anchoring?.cancel()
        releaseBacking()
        // A discard is noted before the file is closed, so a process that dies from here on still
        // removes it on the next start instead of bringing it back.
        if (!keep) Takes.noteDiscard(this, active.uri)

        val end = try {
            recorder?.stop()
            TakeEnd.STOPPED
        } catch (e: RuntimeException) {
            // Thrown when stop() comes before any audio reached the file, or after a recorder error.
            TakeEnd.CUT_OFF
        }
        releaseRecorder()
        // Deleting can take a moment; nothing waits for it.
        if (keep) save(active, end, how) else Takes.discard(this, active.uri)

        mutableLevels.value = FloatArray(0)
        if (watching) {
            unregisterReceiver(shutdownReceiver)
            unregisterReceiver(unlockReceiver)
            audio().removeOnModeChangedListener(callWatch)
            watching = false
        }
        vibrate()
        // The recorder has let go by now, so the sound stays off the take; an unexpected stop gets none.
        if (how == Finish.KEEP) (application as RecorderApp).sounds.done()
        letGo()
    }

    /**
     * Has the stopped recording written out and published ([Takes.finishRecording]), and the wait before its sound
     * cut ([listen]), and keeps the service, in the foreground and awake, until that is done: left alone in the
     * background the app may be put to sleep halfway, and the take would wait for the next start. Meanwhile the
     * notification says that it is being saved, from Stop on, so the pill goes at once; in the app, its card comes
     * down slowly ([Recordings.saving]). Nothing kept is silent only for a take stopped as soon as it began: a longer
     * one with no sound in it is a loss, and is said.
     */
    private fun save(active: RecState.Active, end: TakeEnd, how: Finish) {
        val app = applicationContext
        val lasted = active.elapsedMs() >= HARDLY_BEGUN_MS
        val tell = how == Finish.UNEXPECTED
        val head = active.headMs
        saving++
        holdCpu()
        val done = Takes.finishRecording(this, active.uri, active.elapsedMs(), end) { saved, file ->
            when (saved) {
                Saved.LATER -> Recorder.warn(app, R.string.error_saving)
                Saved.YES -> if (tell) Recorder.warn(app, R.string.error_interrupted)
                Saved.NOTHING -> if (tell || lasted) Recorder.warn(app, R.string.error_lost)
            }
            // Saved whole first; only then is the wait before its sound cut, as any trim is, before its card lands.
            if (saved == Saved.YES && head > 0 && !Trims.trimInBackground(app, file, head, Trims.TO_END_MS).await()) {
                Recorder.notify(app, R.string.error_trim)
            }
        }
        scope.launch {
            showSaving()
            // The cut too, in the foreground: left in the background, the app could be stopped halfway through it.
            done.join()
            saving--
            letGo()
        }
    }

    /** Says in the notification that a take is being saved, unless a new recording has it. */
    private fun showSaving() {
        if (state.value is RecState.Active) return
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(getString(R.string.state_saving))
            .setContentIntent(Recorder.openApp(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    /** Lets the service go, once nothing is being recorded and nothing saved. */
    private fun letGo() {
        if (state.value is RecState.Active || saving > 0) return
        releaseCpu()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /**
     * A service started with startForegroundService() (the widget's Record tap) must call
     * startForeground() before it stops, or Android closes the whole app with a crash. When
     * recording cannot start, keep that promise with a notification removed at once. From
     * Android 14 on it is a short service, which needs no permission (the microphone type
     * does); before that, the microphone type was not checked against the permission.
     */
    private fun settleForeground() {
        try {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_wave)
                .setContentTitle(getString(R.string.app_name))
                .setSilent(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not settle the foreground start", e)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /**
     * Keeps the CPU awake while audio is actually being captured, and only then: taken on
     * start and resume, let go on pause and stop. Not reference-counted, so one release()
     * always lets go, however it was reached.
     */
    private fun holdCpu() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "recorder:recording")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        if (!lock.isHeld) lock.acquire()
    }

    private fun releaseCpu() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    private fun releaseBacking() {
        backing?.release()
        backing = null
        volumeFor?.let {
            unregisterReceiver(volumeReceiver)
            volumeFor = null
        }
    }

    /** Notes the speaker's volume for the overdub [uri] now and at every change, until [releaseBacking]. */
    private fun watchVolume(uri: Uri) {
        volumeFor = uri
        volumeDb = Float.NaN
        ContextCompat.registerReceiver(
            this,
            volumeReceiver,
            IntentFilter(VOLUME_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noteVolume(uri)
    }

    /**
     * Plays the backing at the phone's volume, held under its ceiling on the speaker ([BackingTrack.playAt]), and
     * notes, for the mix, how loud the speaker plays it from the voice's frame now on ([Volume]), so its copy in the
     * voice is taken out at the loudness it had. Every press is noted, over the ceiling too: the voice hushes there.
     */
    private fun noteVolume(uri: Uri) {
        val take = wavTake ?: return
        val audio = audio()
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val db = audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            .coerceAtLeast(QUIETEST_DB)
        if (db == volumeDb) return
        volumeDb = db
        val line = MixNote.volumeLine(Volume(take.written, backing?.playAt(db) ?: db))
        scope.launch(Dispatchers.IO) { Mixdown.note(applicationContext, uri, line) }
    }

    private fun releaseRecorder() {
        // Left registered, older Android builds keep a thread and this service alive for every take.
        watched?.unregisterAudioRecordingCallback(silenceWatch)
        watched = null
        try {
            recorder?.release()
        } catch (e: RuntimeException) {
            Log.w(TAG, "release failed", e)
        }
        recorder = null
        // Waits for the last of a WAV take's sound to reach its raw take, which is written out next.
        wavTake?.release()
        wavTake = null
        try {
            output?.close()
        } catch (e: Exception) {
            Log.w(TAG, "closing the output failed", e)
        }
        output = null
    }

    /** Pushes the current state to the notification and the widget. */
    private fun publish() {
        val active = state.value as? RecState.Active ?: return
        // Only when something changes (start, pause, resume), never on a timer: ColorOS draws
        // the pill on its own and ignores per-frame changes anyway.
        val notification = buildNotification(paused = active.paused)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        RecorderWidget.updateAll(this)
    }

    /**
     * Feeds the on-screen waveform. While no screen shows it, levels are read [AWAY_STEPS] times slower and kept as a
     * legato line rising into the present ([crescendo]), so a screen opened mid-take finds it ready (Serj: "not at
     * the moment of the switch"); the live levels then run on from it.
     */
    private suspend fun sampleLevels() {
        var heard = levels.value
        mutableLevels.subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .collectLatest { watched ->
                val steps = if (watched) 1 else AWAY_STEPS
                readAmplitude() // resets the peak accumulated before
                while (true) {
                    delay(LEVEL_INTERVAL_MS * steps)
                    val active = state.value as? RecState.Active ?: break
                    if (active.paused) continue
                    val level = levelOf(readAmplitude(), active.scale)
                    heard = appendLegato(heard, level, steps, MAX_LEVELS)
                    mutableLevels.value = if (watched) {
                        appendLevel(levels.value, level, MAX_LEVELS)
                    } else {
                        crescendo(heard, CRESCENDO_BARS, CRESCENDO_FLOOR)
                    }
                }
            }
    }

    private fun readAmplitude(): Int = try {
        recorder?.maxAmplitude ?: wavTake?.maxAmplitude() ?: 0
    } catch (e: RuntimeException) {
        0 // the recorder is between states; the next sample will do
    }

    /**
     * Stops and saves before the disk fills up, rather than losing the file to a write error: while there is
     * still room to write the file out from its raw take, which needs as much again as the take has grown to, less what
     * is in the file already ([SaveAhead]).
     */
    private suspend fun watchStorage() {
        while (true) {
            delay(STORAGE_CHECK_MS)
            val active = state.value as? RecState.Active ?: break
            val free = freeBytes()
            val taken = Takes.rawFile(this, active.uri).length() + Takes.wavFile(this, active.uri).length() -
                SaveAhead.written(active.uri)
            if (free < MIN_FREE_BYTES + taken) {
                Recorder.warn(this, R.string.error_storage)
                finish(Finish.KEEP)
                break
            }
        }
    }

    /** Free room in shared storage, where the recordings go; unknown counts as plenty. */
    private fun freeBytes(): Long = try {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    } catch (e: RuntimeException) {
        Long.MAX_VALUE
    }

    /**
     * Stops and saves at the chosen time of a timed recording, or at the 5-hour cap. Paused time does not count; a
     * pause left for [MAX_PAUSE_MS] ends the take, so a forgotten one does not hold the service for days.
     */
    private suspend fun watchLimit() {
        while (true) {
            val active = state.value as? RecState.Active ?: break
            if (active.paused && SystemClock.elapsedRealtime() - pausedAt >= MAX_PAUSE_MS) {
                Recorder.warn(this, R.string.stopped_paused)
                finish(Finish.KEEP)
                break
            }
            val left = timeLeft(active.limitMs, active.elapsedMs())
            if (left == 0L) {
                if (!active.timed) Recorder.warn(this, R.string.stopped_at_cap)
                finish(Finish.KEEP)
                break
            }
            // Wakes right at the limit, or now and then to see whether a pause moved it.
            delay(left.coerceAtMost(LIMIT_CHECK_MS))
        }
    }

    private fun vibrate(effect: VibrationEffect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)) {
        try {
            getSystemService(VibratorManager::class.java)
                ?.defaultVibrator
                ?.vibrate(effect)
        } catch (e: RuntimeException) {
            // Feedback only; never worth failing a recording over.
        }
    }

    private fun buildNotification(paused: Boolean): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun action(requestCode: Int, action: String) =
            PendingIntent.getService(this, requestCode, Recorder.intent(this, action), immutable)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            // The icon is all the pill shows. One icon for both states: when it swapped on
            // Pause/Resume, ColorOS flashed a see-through backdrop behind it in the card.
            .setSmallIcon(R.drawable.ic_wave)
            // The same single line in both states, so the lock-screen capsule and the pill keep
            // one size when you pause and resume. The dim line and the Resume button show pause.
            .setContentTitle(getString(R.string.state_recording))
            .setContentIntent(Recorder.openApp(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(getColor(R.color.record_red))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // No running clock: the status-bar pill would show it next to the icon. The app
            // and the widget show the time.
            .setShowWhen(false)
            // Android 16 "Live Update": asks the system to promote this notification to the
            // status-bar chip, which ColorOS shows as its Fluid Cloud pill. Ignored elsewhere.
            .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        // No second line (no file name, no time): on the lock screen it was clutter, and a
        // line that came and went with Pause made the capsule grow and shrink.
        if (paused) {
            // On the lock screen Resume asks to unlock first, so a touch in a pocket cannot start the microphone.
            val resume = NotificationCompat.Action.Builder(
                0,
                getString(R.string.action_resume),
                action(1, Recorder.ACTION_RESUME),
            ).setAuthenticationRequired(true).build()
            builder.addAction(resume)
        } else {
            builder.addAction(0, getString(R.string.action_pause), action(2, Recorder.ACTION_PAUSE))
        }
        builder.addAction(0, getString(R.string.action_stop_short), action(3, Recorder.ACTION_STOP))
        val notification = builder.build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return notification

        // Live Updates must use one of a few standard layouts. The progress layout is the one
        // ColorOS apps are known to get into Fluid Cloud with. Here it is not a progress bar:
        // the line is always full and one piece (separate segments would be drawn with gaps),
        // solid red while recording, dim while paused. The tracker that would mark "progress"
        // is a blank image. No short text and no clock, so the pill shows only the icon.
        val red = getColor(R.color.record_red)
        val line = Notification.ProgressStyle.Segment(LINE_LENGTH)
            .setColor(if (paused) ColorUtils.blendARGB(red, Color.BLACK, 0.55f) else red)
        val style = Notification.ProgressStyle()
            .setStyledByProgress(false)
            .setProgressSegments(listOf(line))
            .setProgress(LINE_LENGTH)
            .setProgressTrackerIcon(blankIcon)
        return Notification.Builder.recoverBuilder(this, notification)
            .setStyle(style)
            .build()
    }

    /** A recording to play under a new one. */
    private class Overdub(val id: Long, val uri: Uri, val loop: Boolean)

    /** The time a timed recording asked for, never past the cap; the cap itself for a plain one. */
    private fun Intent.limitMs(): Long =
        getLongExtra(Recorder.EXTRA_LIMIT_MS, MAX_RECORDING_MS).coerceIn(1_000, MAX_RECORDING_MS)

    /** The overdub this start asks for, if any (see [Recorder.overdub]). */
    private fun Intent.overdub(): Overdub? {
        val uri = getStringExtra(Recorder.EXTRA_BACKING_URI)?.let(Uri::parse) ?: return null
        val loop = getBooleanExtra(Recorder.EXTRA_BACKING_LOOP, false)
        return Overdub(getLongExtra(Recorder.EXTRA_BACKING_ID, -1), uri, loop)
    }

    companion object {
        const val CHANNEL_ID = "recording"

        /**
         * The recorder at work. Here rather than in the service, and volatile, so [saveOnCrash] reaches
         * it from whichever thread the app is dying on.
         */
        @Volatile
        private var recorder: MediaRecorder? = null

        /**
         * The app is about to die of an uncaught error: closes the recording's file while that can still be
         * done. Closed, it plays, and the next start lists it ([Takes.settleUnfinished]); left open
         * it has no index, and the whole take is lost. Any thread. A WAV take needs nothing: what it heard is on disk.
         */
        fun saveOnCrash() {
            if (state.value !is RecState.Active) return
            try {
                recorder?.stop()
            } catch (e: RuntimeException) {
                // Nothing reached the file, or the recorder had failed already: nothing more can be done.
            }
        }

        // Only this service changes the recording state; everyone else reads it through Recorder.
        private val mutableState = MutableStateFlow<RecState>(RecState.Idle)
        private val mutableLevels = MutableStateFlow(FloatArray(0))
        val state: StateFlow<RecState> = mutableState.asStateFlow()
        val levels: StateFlow<FloatArray> = mutableLevels.asStateFlow()

        /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING, public from Android 16 QPR2 on. */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        private const val TAG = "RecordingService"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 48_000
        private const val LEVEL_INTERVAL_MS = 60L
        private const val MAX_LEVELS = 240

        /** While no screen shows the waveform: how many times slower levels are read, each drawn as that many. */
        private const val AWAY_STEPS = 4

        /** The crescendo a screen opens on mid-take: over how many of the newest bars it rises, from what height. */
        private const val CRESCENDO_BARS = 40
        private const val CRESCENDO_FLOOR = 0.15f
        private const val STORAGE_CHECK_MS = 15_000L

        /** Android's word that a volume changed: hidden, yet sent at once (the settings it keeps follow 0.5 s late). */
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

        /** A muted speaker counts as this quiet, so the mix's sums stay finite. */
        private const val QUIETEST_DB = -60f

        /** How long a take started on sound waits for it ([listen]) before it is dropped. */
        private const val LISTEN_MS = 10 * 60 * 1000L

        /** A take stopped sooner than this may hold no sound yet, and goes without a word. */
        private const val HARDLY_BEGUN_MS = 2_000L

        private const val LIMIT_CHECK_MS = 1_000L

        /** A take paused this long is saved and ended ([watchLimit]). */
        private const val MAX_PAUSE_MS = 12 * 60 * 60 * 1000L

        /** A Record tap whose file work takes longer than this is noted in the error log. */
        private const val SLOW_START_MS = 300L

        /** The two buzzes when a call ends with the take paused: wait, buzz, gap, buzz, in ms. */
        private val CALL_ENDED_BUZZ_MS = longArrayOf(0, 200, 150, 200)

        /** How long after each start the clocks are first asked for the mix ([anchorBacking]), settled by then... */
        private const val ANCHOR_WAIT_MS = 500L

        /** ...and how often in all, that far apart, before the run is left as started together. */
        private const val ANCHOR_TRIES = 10
        private const val MIN_FREE_BYTES = 64L * 1024 * 1024
        private const val LINE_LENGTH = 100

        /** Stands in for the progress tracker, so nothing marks a position on the line. */
        private val blankIcon: Icon by lazy {
            Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        }
    }
}
