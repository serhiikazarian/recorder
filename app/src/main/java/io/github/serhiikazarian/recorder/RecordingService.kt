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
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the microphone. Runs as a foreground service so a recording keeps going
 * with the screen off or the app swiped away.
 */
class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recorder: MediaRecorder? = null
    private var output: ParcelFileDescriptor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var jobs: Job? = null
    private var shutdownRegistered = false

    /** The phone is powering off: close the file properly while we still can. */
    private val shutdownReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finish(keep = true)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            Recorder.ACTION_START -> start()
            Recorder.ACTION_STOP -> finish(keep = true)
            Recorder.ACTION_DISCARD -> finish(keep = false)
            Recorder.ACTION_PAUSE -> pause()
            Recorder.ACTION_RESUME -> resume()
        }
        if (Recorder.state.value is RecState.Idle) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Normally already idle; this covers the system tearing the service down.
        finish(keep = true)
        scope.cancel()
        super.onDestroy()
    }

    private fun start() {
        if (Recorder.state.value is RecState.Active) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Recorder.notify(this, R.string.error_start)
            return
        }
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(name = "", elapsedMs = 0, paused = false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: RuntimeException) {
            Log.e(TAG, "Not allowed to start the microphone service", e)
            Recorder.notify(this, R.string.error_start)
            return
        }

        var created: Uri? = null
        try {
            val (uri, name) = Recordings.create(this)
            created = uri
            openRecorder(uri)
            vibrate()
            recorder!!.start()
            Recorder.levels.value = FloatArray(0)
            Recorder.state.value = RecState.Active(
                uri = uri,
                name = name,
                accumulatedMs = 0,
                resumedAt = SystemClock.elapsedRealtime(),
            )
            // If the process dies before finish(), the next start cleans up the unfinished file.
            Recordings.rememberInProgress(this, uri)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            releaseRecorder()
            created?.let { Recordings.delete(this, it) }
            Recorder.notify(this, R.string.error_start)
            stopForeground(STOP_FOREGROUND_REMOVE)
            return
        }

        holdCpu()
        ContextCompat.registerReceiver(
            this,
            shutdownReceiver,
            IntentFilter(Intent.ACTION_SHUTDOWN),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        shutdownRegistered = true
        jobs = scope.launch {
            launch { sampleLevels() }
            launch { watchStorage() }
            launch { animatePill() }
        }
        publish()
    }

    /** Prepares a recorder writing to [uri]: stereo first, mono if the device refuses. */
    private fun openRecorder(uri: Uri) {
        var lastError: Exception? = null
        for (channels in intArrayOf(2, 1)) {
            try {
                val fd = contentResolver.openFileDescriptor(uri, "rwt")
                    ?: error("Cannot open $uri for writing")
                output = fd
                recorder = MediaRecorder(this).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioChannels(channels)
                    setAudioSamplingRate(SAMPLE_RATE)
                    setAudioEncodingBitRate(BIT_RATE_PER_CHANNEL * channels)
                    setOutputFile(fd.fileDescriptor)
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
                return
            } catch (e: Exception) {
                Log.w(TAG, "Recorder setup failed with $channels channel(s)", e)
                lastError = e
                releaseRecorder()
            }
        }
        throw lastError ?: IllegalStateException("Recorder setup failed")
    }

    private fun pause() {
        val active = Recorder.state.value as? RecState.Active ?: return
        if (active.paused) return
        try {
            recorder?.pause()
        } catch (e: RuntimeException) {
            Log.w(TAG, "pause failed", e)
            return
        }
        Recorder.state.value = active.copy(accumulatedMs = active.elapsedMs(), resumedAt = null)
        // Nothing is being captured, so the phone may sleep until Resume.
        releaseCpu()
        publish()
    }

    private fun resume() {
        val active = Recorder.state.value as? RecState.Active ?: return
        if (!active.paused) return
        try {
            recorder?.resume()
        } catch (e: RuntimeException) {
            Log.w(TAG, "resume failed", e)
            return
        }
        holdCpu()
        Recorder.state.value = active.copy(resumedAt = SystemClock.elapsedRealtime())
        publish()
    }

    /** The recorder gave up on its own; tell the user whether anything could be saved. */
    private fun stopUnexpectedly() {
        if (Recorder.state.value !is RecState.Active) return
        val saved = finish(keep = true)
        Recorder.notify(this, if (saved) R.string.error_interrupted else R.string.error_lost)
    }

    /**
     * Ends the recording. With [keep] false, or if nothing usable was captured, the file is removed.
     * @return true if a file was kept
     */
    private fun finish(keep: Boolean): Boolean {
        val active = Recorder.state.value as? RecState.Active ?: return false
        // Flip the state first so a re-entrant call (error listener, onDestroy) is a no-op.
        Recorder.state.value = RecState.Idle
        jobs?.cancel()
        jobs = null

        var valid = true
        try {
            recorder?.stop()
        } catch (e: RuntimeException) {
            // Thrown when stop() comes before any audio reached the file, or after a recorder
            // error. Either way the file was never finished and cannot be played.
            valid = false
        }
        releaseRecorder()
        val saved = keep && valid
        if (!saved) Recordings.delete(this, active.uri)
        Recordings.forgetInProgress(this)

        Recorder.levels.value = FloatArray(0)
        if (shutdownRegistered) {
            unregisterReceiver(shutdownReceiver)
            shutdownRegistered = false
        }
        releaseCpu()
        vibrate()
        RecorderWidget.updateAll(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return saved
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

    private fun releaseRecorder() {
        try {
            recorder?.release()
        } catch (e: RuntimeException) {
            Log.w(TAG, "release failed", e)
        }
        recorder = null
        try {
            output?.close()
        } catch (e: Exception) {
            Log.w(TAG, "closing the output failed", e)
        }
        output = null
    }

    /** Pushes the current state to the notification and the widget. */
    private fun publish() {
        val active = Recorder.state.value as? RecState.Active ?: return
        publishNotification(active)
        RecorderWidget.updateAll(this)
    }

    private fun publishNotification(active: RecState.Active, frame: Int = 0, level: Float = 0f) {
        val notification =
            buildNotification(active.name, active.elapsedMs(), active.paused, frame, level)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification)
    }

    /**
     * Brings the Live Update to life while recording: the pill's wave icon steps through
     * [WAVE_FRAMES], and the bar in the expanded card shows the current sound level.
     * Notification icons can't animate by themselves, so this re-posts the notification a
     * few times a second, well under the system's limit. Only while the screen is on and
     * audio is being captured: nobody sees it otherwise, and the phone stays idle.
     */
    private suspend fun animatePill() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        val power = getSystemService(PowerManager::class.java)
        var frame = 0
        while (true) {
            delay(PILL_FRAME_MS)
            val active = Recorder.state.value as? RecState.Active ?: break
            if (active.paused || !power.isInteractive) continue
            frame = (frame + 1) % WAVE_FRAMES.size
            publishNotification(active, frame, currentLevel())
        }
    }

    /**
     * The loudest level since the last frame. While the app's waveform is on screen it
     * owns the recorder's peak reading, so the level comes from its recent samples instead.
     */
    private fun currentLevel(): Float {
        if (Recorder.levels.subscriptionCount.value == 0) return levelFromAmplitude(readAmplitude())
        val recent = Recorder.levels.value
        var peak = 0f
        for (i in maxOf(0, recent.size - SAMPLES_PER_FRAME) until recent.size) {
            peak = maxOf(peak, recent[i])
        }
        return peak
    }

    /** Feeds the on-screen waveform, and only while a screen is actually showing it. */
    private suspend fun sampleLevels() {
        Recorder.levels.subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .collectLatest { watched ->
                if (!watched) return@collectLatest
                readAmplitude() // resets the peak accumulated while nobody watched
                while (true) {
                    delay(LEVEL_INTERVAL_MS)
                    val active = Recorder.state.value as? RecState.Active ?: break
                    if (active.paused) continue
                    Recorder.levels.value = appendLevel(
                        Recorder.levels.value,
                        levelFromAmplitude(readAmplitude()),
                        MAX_LEVELS,
                    )
                }
            }
    }

    private fun readAmplitude(): Int = try {
        recorder?.maxAmplitude ?: 0
    } catch (e: RuntimeException) {
        0 // the recorder is between states; the next sample will do
    }

    /** Stops and saves before the disk fills up, rather than losing the file to a write error. */
    private suspend fun watchStorage() {
        while (true) {
            delay(STORAGE_CHECK_MS)
            val free = try {
                StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            } catch (e: RuntimeException) {
                Long.MAX_VALUE
            }
            if (free < MIN_FREE_BYTES) {
                Recorder.notify(this, R.string.error_storage)
                finish(keep = true)
                break
            }
        }
    }

    private fun vibrate() {
        try {
            getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        } catch (e: RuntimeException) {
            // Feedback only; never worth failing a recording over.
        }
    }

    private fun buildNotification(
        name: String,
        elapsedMs: Long,
        paused: Boolean,
        frame: Int = 0,
        level: Float = 0f,
    ): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), immutable,
        )
        fun action(requestCode: Int, action: String) =
            PendingIntent.getService(this, requestCode, Recorder.intent(this, action), immutable)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            // The icon is all the pill shows: a moving sound wave while recording, pause bars
            // while paused.
            .setSmallIcon(if (paused) R.drawable.ic_pause else WAVE_FRAMES[frame % WAVE_FRAMES.size])
            .setContentTitle(getString(if (paused) R.string.state_paused else R.string.state_recording))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(getColor(R.color.record_red))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Android 16 "Live Update": asks the system to promote this notification to the
            // status-bar chip, which ColorOS shows as its Fluid Cloud pill. Ignored elsewhere.
            .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        if (paused) {
            builder.setContentText(formatClock(elapsedMs)).setShowWhen(false)
            builder.addAction(0, getString(R.string.action_resume), action(1, Recorder.ACTION_RESUME))
        } else {
            // No running clock: the status-bar pill would show it next to the icon. The app
            // and the widget show the time.
            builder.setContentText(name).setShowWhen(false)
            builder.addAction(0, getString(R.string.action_pause), action(2, Recorder.ACTION_PAUSE))
        }
        builder.addAction(0, getString(R.string.action_stop_short), action(3, Recorder.ACTION_STOP))
        val notification = builder.build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return notification

        // Live Updates must use one of a few standard layouts. The progress layout is the one
        // ColorOS apps are known to get into Fluid Cloud with. Its bar is a red sound-level
        // meter here, moving with the voice while recording and empty while paused. No short
        // text and no clock, so the pill shows only the icon.
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(
                listOf(Notification.ProgressStyle.Segment(LEVEL_STEPS).setColor(getColor(R.color.record_red))),
            )
            .setProgress(if (paused) 0 else (level.coerceIn(0f, 1f) * LEVEL_STEPS).toInt())
        return Notification.Builder.recoverBuilder(this, notification)
            .setStyle(style)
            .build()
            .also { if (!it.hasPromotableCharacteristics()) Log.w(TAG, "Notification is not promotable") }
    }

    companion object {
        const val CHANNEL_ID = "recording"

        /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING, public from Android 16 QPR2 on. */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        private const val TAG = "RecordingService"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 48_000
        private const val BIT_RATE_PER_CHANNEL = 128_000
        private const val LEVEL_INTERVAL_MS = 60L
        private const val MAX_LEVELS = 240
        private const val STORAGE_CHECK_MS = 15_000L
        private const val MIN_FREE_BYTES = 64L * 1024 * 1024
        private const val PILL_FRAME_MS = 350L
        private val SAMPLES_PER_FRAME = (PILL_FRAME_MS / LEVEL_INTERVAL_MS).toInt()
        private const val LEVEL_STEPS = 100
        private val WAVE_FRAMES = intArrayOf(
            R.drawable.ic_wave,
            R.drawable.ic_wave_1,
            R.drawable.ic_wave_2,
            R.drawable.ic_wave_3,
        )
    }
}
