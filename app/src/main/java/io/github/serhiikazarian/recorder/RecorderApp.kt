package io.github.serhiikazarian.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Short file jobs that must finish even after every screen and the service have gone: publishing
 * or deleting a recording, cleaning up at startup. Lives as long as the process; one failing job
 * never cancels the others.
 */
internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

class RecorderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            RecordingService.CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        // A fresh process is never recording: bring a widget left over from a killed
        // process back to its idle look.
        RecorderWidget.updateAll(this)

        // ...a recording or a trim cut off by the process dying (a crash, the system reclaiming
        // memory, the microphone permission revoked) may have left an unfinished file behind,
        // and an update downloaded by the previous process is no longer needed. Read now, before
        // a new recording can take its place.
        val interrupted = Recordings.interrupted(this)
        appScope.launch {
            interrupted?.let { Recordings.settleInterrupted(this@RecorderApp, it) }
            Recordings.finishInterruptedTrim(this@RecorderApp)
            Recordings.recoverHidden(this@RecorderApp)
            Updater.clearDownloads(this@RecorderApp)
        }
    }
}
