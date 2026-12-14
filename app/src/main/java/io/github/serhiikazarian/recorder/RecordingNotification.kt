package io.github.serhiikazarian.recorder

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.graphics.ColorUtils

/** The recording service's notification: the pill while recording, a line while saving, a blank to stop at once. */
internal object RecordingNotification {
    const val CHANNEL_ID = "recording"
    const val ID = 1

    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING, public from Android 16 QPR2 on. */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val LINE_LENGTH = 100

    /** Stands in for the progress tracker, so nothing marks a position on the line. */
    private val blankIcon: Icon by lazy {
        Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    }

    /** While recording: the pill, with Pause or Resume, and Stop. */
    fun recording(context: Context, paused: Boolean): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun action(requestCode: Int, action: String) =
            PendingIntent.getService(context, requestCode, Recorder.intent(context, action), immutable)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            // The icon is all the pill shows. One icon for both states: when it swapped on
            // Pause/Resume, ColorOS flashed a see-through backdrop behind it in the card.
            .setSmallIcon(R.drawable.ic_wave)
            // The same single line in both states, so the lock-screen capsule and the pill keep
            // one size when you pause and resume. The dim line and the Resume button show pause.
            .setContentTitle(context.getString(R.string.state_recording))
            .setContentIntent(Recorder.openApp(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(context.getColor(R.color.record_red))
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
                context.getString(R.string.action_resume),
                action(1, Recorder.ACTION_RESUME),
            ).setAuthenticationRequired(true).build()
            builder.addAction(resume)
        } else {
            builder.addAction(0, context.getString(R.string.action_pause), action(2, Recorder.ACTION_PAUSE))
        }
        builder.addAction(0, context.getString(R.string.action_stop_short), action(3, Recorder.ACTION_STOP))
        val notification = builder.build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return notification

        // Live Updates must use one of a few standard layouts. The progress layout is the one
        // ColorOS apps are known to get into Fluid Cloud with. Here it is not a progress bar:
        // the line is always full and one piece (separate segments would be drawn with gaps),
        // solid red while recording, dim while paused. The tracker that would mark "progress"
        // is a blank image. No short text and no clock, so the pill shows only the icon.
        val red = context.getColor(R.color.record_red)
        val line = Notification.ProgressStyle.Segment(LINE_LENGTH)
            .setColor(if (paused) ColorUtils.blendARGB(red, Color.BLACK, 0.55f) else red)
        val style = Notification.ProgressStyle()
            .setStyledByProgress(false)
            .setProgressSegments(listOf(line))
            .setProgress(LINE_LENGTH)
            .setProgressTrackerIcon(blankIcon)
        return Notification.Builder.recoverBuilder(context, notification)
            .setStyle(style)
            .build()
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
