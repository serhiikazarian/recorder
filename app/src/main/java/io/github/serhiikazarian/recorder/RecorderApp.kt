package io.github.serhiikazarian.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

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
    }
}
