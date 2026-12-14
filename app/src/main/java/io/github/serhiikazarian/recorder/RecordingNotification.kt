package io.github.serhiikazarian.recorder

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat

/** The recording service's notification: the pill while recording, a line while saving, a blank to stop at once. */
internal object RecordingNotification {
    const val CHANNEL_ID = "recording"
    const val ID = 1

    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING, public from Android 16 QPR2 on. */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    /** While recording: the pill, the take's time (ticking, or still while paused), Pause or Resume, and Stop. */
    fun recording(context: Context, paused: Boolean, elapsedMs: Long): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun action(requestCode: Int, action: String) =
            PendingIntent.getService(context, requestCode, Recorder.intent(context, action), immutable)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            // One icon for both states: when it swapped on
            // Pause/Resume, ColorOS flashed a see-through backdrop behind it in the card.
            .setSmallIcon(R.drawable.ic_wave)
            // The same single line in both states, so the lock-screen capsule and the pill keep
            // one size when you pause and resume. The still time and the Resume button show pause.
            .setContentTitle(context.getString(R.string.state_recording))
            .setContentIntent(Recorder.openApp(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(context.getColor(R.color.record_red))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Android 16 "Live Update": asks the system to promote this notification to the
            // status-bar chip, which ColorOS shows as its Fluid Cloud pill. Ignored elsewhere.
            .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        // The take's time in the header (and next to the pill's icon): the system ticks it while
        // recording, with no updates from here; while paused it is the same time standing still.
        // No progress layout: its full-width line said nothing (Serj: "this ugly red line").
        if (paused) {
            builder.setShowWhen(false).setSubText(formatClock(elapsedMs))
            // On the lock screen Resume asks to unlock first, so a touch in a pocket cannot start the microphone.
            val resume = NotificationCompat.Action.Builder(
                0,
                context.getString(R.string.action_resume),
                action(1, Recorder.ACTION_RESUME),
            ).setAuthenticationRequired(true).build()
            builder.addAction(resume)
        } else {
            builder.setShowWhen(true).setUsesChronometer(true).setWhen(System.currentTimeMillis() - elapsedMs)
            builder.addAction(0, context.getString(R.string.action_pause), action(2, Recorder.ACTION_PAUSE))
        }
        builder.addAction(0, context.getString(R.string.action_stop_short), action(3, Recorder.ACTION_STOP))
        return builder.build()
    }

    /** Saving a take, with no new one recording. */
    fun saving(context: Context): Notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_wave)
        .setContentTitle(context.getString(R.string.state_saving))
        .setContentIntent(Recorder.openApp(context))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setShowWhen(false)
        .build()

    /** The promise of a foreground start kept when recording could not start: removed at once. */
    fun blank(context: Context): Notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_wave)
        .setContentTitle(context.getString(R.string.app_name))
        .setSilent(true)
        .build()
}
