package io.github.serhiikazarian.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlin.concurrent.thread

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

        // ...and a recording cut off by the process dying (a crash, the system reclaiming
        // memory, the microphone permission revoked) left an unfinished file behind.
        Recordings.takeInterrupted(this)?.let { uri ->
            thread(name = "leftover-cleanup", isDaemon = true) { Recordings.discardIfBroken(this, uri) }
        }
    }
}
