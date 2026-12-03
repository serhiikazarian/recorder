package io.github.serhiikazarian.recorder

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.RemoteViews

/** The home-screen pill: a timer on the left, one record/stop button on the right. No text label. */
class RecorderWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, buildViews(context))
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RecorderWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, buildViews(context))
        }

        private fun buildViews(context: Context): RemoteViews {
            val state = Recorder.state.value
            val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val views = RemoteViews(context.packageName, R.layout.widget_recorder)

            views.setOnClickPendingIntent(
                R.id.widget_open,
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), immutable),
            )

            when (state) {
                is RecState.Idle -> {
                    views.showStaticTime(formatClock(0))
                    views.setImageViewResource(R.id.widget_button, R.drawable.widget_button_record)
                    views.setContentDescription(R.id.widget_button, context.getString(R.string.action_record))
                    views.setOnClickPendingIntent(R.id.widget_button, recordIntent(context, immutable))
                }

                is RecState.Active -> {
                    if (state.paused) {
                        views.showStaticTime(formatClock(state.elapsedMs()))
                    } else {
                        views.showRunningTime(SystemClock.elapsedRealtime() - state.elapsedMs())
                    }
                    views.setImageViewResource(R.id.widget_button, R.drawable.widget_button_stop)
                    views.setContentDescription(R.id.widget_button, context.getString(R.string.action_stop))
                    views.setOnClickPendingIntent(
                        R.id.widget_button,
                        PendingIntent.getBroadcast(
                            context,
                            2,
                            Intent(context, WidgetActionReceiver::class.java).setAction(Recorder.ACTION_STOP),
                            immutable,
                        ),
                    )
                }
            }
            return views
        }

        /**
         * The record tap goes straight to the recording service. Anything that opens an
         * activity, even an invisible one, makes the launcher play its "app opening"
         * animation from the widget, which looks like the whole widget jumps.
         *
         * Android lets a microphone service start from a widget tap without any activity
         * on screen, because the tap reaches us through the launcher, which is visible.
         * Only when the microphone permission is still missing does the tap open the app,
         * where the permission can be asked for.
         */
        private fun recordIntent(context: Context, flags: Int): PendingIntent =
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                PendingIntent.getForegroundService(context, 1, Recorder.intent(context, Recorder.ACTION_START), flags)
            } else {
                PendingIntent.getActivity(
                    context,
                    3,
                    Intent(context, MainActivity::class.java)
                        .setAction(Recorder.ACTION_START)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    flags,
                )
            }

        /*
         * The time is one Chronometer, always visible, so nothing is swapped or re-laid out
         * when recording starts, pauses or stops. RemoteViews actions run in the order they
         * are added, and setBase() redraws the text with whatever format is set at that
         * moment, so the format always goes first.
         */

        /** A ticking clock counting from [base] (an [SystemClock.elapsedRealtime] value). */
        private fun RemoteViews.showRunningTime(base: Long) {
            setString(R.id.widget_time, "setFormat", null)
            setChronometer(R.id.widget_time, base, null, true)
        }

        /**
         * A frozen time. The text is the format itself (it has no %s), so the clock reads
         * [text] at once and keeps reading it, even when the launcher redraws the widget
         * later, for example on returning to the home screen.
         */
        private fun RemoteViews.showStaticTime(text: String) {
            setString(R.id.widget_time, "setFormat", text)
            setChronometer(R.id.widget_time, SystemClock.elapsedRealtime(), text, false)
        }
    }
}

/**
 * Receives the widget's stop tap. Going through a receiver (rather than straight to
 * the service) means a widget left showing "recording" by a killed process simply
 * snaps back to idle when tapped.
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Recorder.ACTION_STOP && Recorder.state.value is RecState.Active) {
            Recorder.stop(context)
        } else {
            RecorderWidget.updateAll(context)
        }
    }
}
