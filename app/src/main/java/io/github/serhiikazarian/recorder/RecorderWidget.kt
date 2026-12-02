package io.github.serhiikazarian.recorder

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

/** The home-screen pill: a timer on the left, one record/stop button on the right. */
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

        fun buildViews(context: Context, state: RecState = Recorder.state.value): RemoteViews {
            val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val views = RemoteViews(context.packageName, R.layout.widget_recorder)

            views.setOnClickPendingIntent(
                R.id.widget_open,
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), immutable),
            )

            when (state) {
                is RecState.Idle -> {
                    views.showStaticTime(formatClock(0))
                    views.setTextViewText(R.id.widget_label, context.getString(R.string.app_name))
                    views.setImageViewResource(R.id.widget_button, R.drawable.widget_button_record)
                    views.setContentDescription(R.id.widget_button, context.getString(R.string.action_record))
                    views.setOnClickPendingIntent(
                        R.id.widget_button,
                        PendingIntent.getActivity(
                            context,
                            1,
                            Intent(context, QuickRecordActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                            immutable,
                        ),
                    )
                }

                is RecState.Active -> {
                    if (state.paused) {
                        // A stopped Chronometer would recompute its text whenever the launcher
                        // re-inflates the widget, so a frozen time is shown as plain text.
                        views.showStaticTime(formatClock(state.elapsedMs()))
                    } else {
                        views.setViewVisibility(R.id.widget_time_static, View.GONE)
                        views.setViewVisibility(R.id.widget_time, View.VISIBLE)
                        views.setChronometer(
                            R.id.widget_time,
                            SystemClock.elapsedRealtime() - state.elapsedMs(),
                            null,
                            true,
                        )
                    }
                    views.setTextViewText(
                        R.id.widget_label,
                        context.getString(if (state.paused) R.string.state_paused else R.string.state_recording),
                    )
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

        private fun RemoteViews.showStaticTime(text: String) {
            setChronometer(R.id.widget_time, SystemClock.elapsedRealtime(), null, false)
            setViewVisibility(R.id.widget_time, View.GONE)
            setViewVisibility(R.id.widget_time_static, View.VISIBLE)
            setTextViewText(R.id.widget_time_static, text)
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
