package io.github.serhiikazarian.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Short file jobs that must finish even after every screen and the service have gone: publishing
 * or deleting a recording, cleaning up at startup. Lives as long as the process; one failing job
 * never cancels the others.
 */
internal val appScope = CoroutineScope(
    // A file job that fails is logged, never fatal: what it left undone is noted and tried again at the next start.
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
        Log.e(Recorder.TAG, "A file job failed", e)
    },
)

/** Whole settings files of removed features: an early playback setting (1.18-1.19) and marks (1.84-1.87). */
private val RETIRED_SETTINGS = listOf("playback", "markers")

/** Notification channels no longer used, whose look is fixed: playback before 5.31, and its folded-away one (5.31). */
private val RETIRED_CHANNELS = listOf("playback", "playback_quiet")

class RecorderApp : Application() {
    /** The interface sounds, loaded at start so the screen and the recording service find them ready. */
    lateinit var sounds: Sounds
        private set

    override fun onCreate() {
        super.onCreate()
        Log.keepIn(filesDir)
        sounds = Sounds(this)
        saveRecordingOnCrash()
        val channels = listOf(
            Triple(RecordingNotification.CHANNEL_ID, R.string.notification_channel, NotificationManager.IMPORTANCE_LOW),
            Triple(PlaySession.CHANNEL_ID, R.string.playback_channel, NotificationManager.IMPORTANCE_LOW),
            Triple(Recorder.PROBLEM_CHANNEL_ID, R.string.problem_channel, NotificationManager.IMPORTANCE_HIGH),
        ).map { (id, name, importance) ->
            NotificationChannel(id, getString(name), importance).apply { setShowBadge(false) }
        }
        getSystemService(NotificationManager::class.java).run {
            createNotificationChannels(channels)
            RETIRED_CHANNELS.forEach(::deleteNotificationChannel)
        }

        // A fresh process is never recording: bring a widget left over from a killed
        // process back to its idle look.
        RecorderWidget.updateAll(this)

        // ...a recording or a trim cut off by the process dying (a crash, the system reclaiming
        // memory, the microphone permission revoked) may have left an unfinished file behind,
        // and an update downloaded by the previous process is no longer needed. Read now, before
        // a new recording can take its place.
        val unfinished = Takes.unfinished(this)
        // A recording an interrupted trim was rewriting stays shut until the trim is finished, so its half-written
        // file is never played or shared; one an earlier install made may need the user's yes first (Trims.stuckTrim).
        Trims.holdInterruptedTrim(this)
        appScope.launch {
            unfinished.forEach { (uri, step) -> Takes.settleUnfinished(this@RecorderApp, uri, step) }
            Takes.clearBackings(this@RecorderApp)
            Trims.settleInterruptedTrim(this@RecorderApp)
            Updater.clearDownloads(this@RecorderApp)
            forgetRetiredSettings()
        }
    }

    /** Settings of removed features, still on phones that had them; nothing reads them any more. */
    private fun forgetRetiredSettings() {
        RETIRED_SETTINGS.forEach { deleteSharedPreferences(it) }
        AudioInput.forgetRawSound(this)
    }

    /**
     * An uncaught error anywhere in the app ends the process, the recording service with it. The take being
     * recorded must not go with it: its file is closed first, then the error goes on to Android as before.
     */
    private fun saveRecordingOnCrash() {
        val onward = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                RecordingService.saveOnCrash()
                Log.e(Recorder.TAG, "The app stopped on an error", error)
            } finally {
                onward?.uncaughtException(thread, error)
            }
        }
    }
}
