package io.github.serhiikazarian.recorder

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface RecState {
    data object Idle : RecState

    /**
     * @param accumulatedMs time captured before the current run (i.e. before the last resume)
     * @param resumedAt [SystemClock.elapsedRealtime] at which the current run began, null while paused
     * @param backingId the recording playing underneath, for an overdub; null for a plain recording
     */
    data class Active(
        val uri: Uri,
        val name: String,
        val accumulatedMs: Long,
        val resumedAt: Long?,
        val backingId: Long? = null,
        /** Captured time at which it stops and saves itself: the chosen time of a timed recording, or the cap. */
        val limitMs: Long = MAX_RECORDING_MS,
        /** Recorded on the clean path (music mode, or an overdub's voice): its waveform reads on [LevelScale.MUSIC]. */
        val music: Boolean = false,
        /** Started on sound (the countdown's): recording, but waiting for a voice or music ([awaitSound]). */
        val listening: Boolean = false,
        /** Recorded before the sound came, in ms: cut from the front once saved, and left out of the time shown. */
        val headMs: Long = 0,
    ) : RecState {
        /** The scale its waveform reads on. */
        val scale: LevelScale get() = if (music) LevelScale.MUSIC else LevelScale.SPEECH

        /** Stopping at a time the user chose, rather than at the cap. */
        val timed: Boolean get() = limitMs < MAX_RECORDING_MS

        val paused: Boolean get() = resumedAt == null

        fun elapsedMs(now: Long = SystemClock.elapsedRealtime()): Long = capturedMs(accumulatedMs, resumedAt, now)

        /** The time stands still where it shows: paused, or still [listening], when it would only jump back after. */
        val still: Boolean get() = paused || listening

        /** The time to show: none yet while [listening], as the take's time starts at its sound. */
        fun shownMs(): Long = if (listening) 0 else elapsedMs()
    }
}

/**
 * Time captured so far: what was recorded before the last resume, plus the current run if
 * one is going; never below nothing, though a start on sound counts back from its sound. Separate from
 * [RecState.Active] so it can be tested without Android.
 */
internal fun capturedMs(accumulatedMs: Long, resumedAt: Long?, now: Long): Long =
    (accumulatedMs + (resumedAt?.let { (now - it).coerceAtLeast(0) } ?: 0L)).coerceAtLeast(0)

/**
 * How much of an overdub's backing, [lengthMs] long, has played once the take has captured [capturedMs], 0..1:
 * the two start, pause and resume together. A looped backing starts over each turn; one that has ended stays at 1.
 */
internal fun backingShare(capturedMs: Long, lengthMs: Long, loop: Boolean): Float = when {
    lengthMs <= 0 -> 1f
    loop -> (capturedMs % lengthMs).toFloat() / lengthMs
    else -> (capturedMs.toFloat() / lengthMs).coerceAtMost(1f)
}

/** Process-wide recording state, shared by the service, the app UI and the widget. */
object Recorder {
    internal const val TAG = "Recorder"

    const val ACTION_START = "io.github.serhiikazarian.recorder.action.START"

    /**
     * The screen's door for the home screen's Record shortcut and the widget, an alias no other app may open: a take
     * starts on opening the app only through it (the manifest's activity-alias).
     */
    const val RECORD_SHORTCUT = "io.github.serhiikazarian.recorder.RecordShortcut"
    const val ACTION_STOP = "io.github.serhiikazarian.recorder.action.STOP"
    const val ACTION_PAUSE = "io.github.serhiikazarian.recorder.action.PAUSE"
    const val ACTION_RESUME = "io.github.serhiikazarian.recorder.action.RESUME"
    const val ACTION_DISCARD = "io.github.serhiikazarian.recorder.action.DISCARD"
    const val EXTRA_BACKING_ID = "io.github.serhiikazarian.recorder.extra.BACKING_ID"
    const val EXTRA_BACKING_URI = "io.github.serhiikazarian.recorder.extra.BACKING_URI"
    const val EXTRA_BACKING_LOOP = "io.github.serhiikazarian.recorder.extra.BACKING_LOOP"
    const val EXTRA_LIMIT_MS = "io.github.serhiikazarian.recorder.extra.LIMIT_MS"
    const val EXTRA_ON_SOUND = "io.github.serhiikazarian.recorder.extra.ON_SOUND"

    /** The channel of [warn]'s notifications: heard and shown over other apps, unlike the recording's own. */
    const val PROBLEM_CHANNEL_ID = "problems"

    /** Read-only here: only [RecordingService] changes it. */
    val state: StateFlow<RecState> = RecordingService.state

    /** Recent input levels, oldest first, each 0..1. Only filled while someone is collecting. */
    val levels: StateFlow<FloatArray> = LiveLevels.levels

    private val mutableMessages = MutableSharedFlow<Int>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** One-off user-facing messages (string resource ids), sent with [notify]. */
    val messages: SharedFlow<Int> = mutableMessages.asSharedFlow()

    /**
     * Must be called while the app is in the foreground (an activity is on screen):
     * that is the condition under which Android lets a microphone service start.
     * The widget does not use this; it starts the service through its own PendingIntent.
     * With [limitMs], it stops and saves itself after that much recorded time (a timed recording); [onSound], it
     * begins once a voice or music is heard (the countdown's).
     */
    fun start(context: Context, limitMs: Long? = null, onSound: Boolean = false): Boolean = send(
        context,
        intent(context, ACTION_START)
            .putExtra(EXTRA_ON_SOUND, onSound)
            .apply { limitMs?.let { putExtra(EXTRA_LIMIT_MS, it) } },
    )

    /**
     * Starts a new recording with [recording] playing quietly underneath, on repeat if [loop].
     * The service plays it, so it carries on wherever the recording does. Same rules as [start].
     */
    fun overdub(context: Context, recording: Recording, loop: Boolean): Boolean = send(
        context,
        intent(context, ACTION_START)
            .putExtra(EXTRA_BACKING_ID, recording.id)
            .putExtra(EXTRA_BACKING_URI, recording.uri.toString())
            .putExtra(EXTRA_BACKING_LOOP, loop),
    )

    fun stop(context: Context) = sendIfActive(context, ACTION_STOP)
    fun pause(context: Context) = sendIfActive(context, ACTION_PAUSE)
    fun resume(context: Context) = sendIfActive(context, ACTION_RESUME)
    fun discard(context: Context) = sendIfActive(context, ACTION_DISCARD)

    fun intent(context: Context, action: String): Intent =
        Intent(context, RecordingService::class.java).setAction(action)

    /** A tap that opens the app: the notifications' and the widget's. */
    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun sendIfActive(context: Context, action: String) {
        if (state.value is RecState.Active) send(context, intent(context, action))
    }

    /** Shows a message in the app if it is on screen, as a toast otherwise. Safe from any thread. */
    fun notify(context: Context, message: Int) {
        if (mutableMessages.subscriptionCount.value > 0) {
            mutableMessages.tryEmit(message)
            return
        }
        val app = context.applicationContext
        Log.w(TAG, "Told while out of view: ${app.resources.getResourceEntryName(message)}")
        val show = Runnable { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
        // A toast needs a thread with a message loop; the main one always has it.
        if (Looper.myLooper() == Looper.getMainLooper()) show.run() else mainHandler.post(show)
    }

    /**
     * As [notify], for a take that ended or went silent by itself. Out of the app a toast is gone in seconds, unseen
     * with the phone in a pocket: there it is a notification that stays until tapped, one for each kind of message.
     * With notifications off, a toast as before.
     */
    fun warn(context: Context, message: Int) {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java)
        if (mutableMessages.subscriptionCount.value > 0 || !manager.areNotificationsEnabled()) {
            return notify(app, message)
        }
        Log.w(TAG, "Told while out of view: ${app.resources.getResourceEntryName(message)}")
        val text = app.getString(message)
        val notification = NotificationCompat.Builder(app, PROBLEM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(app))
            .setAutoCancel(true)
            .build()
        manager.notify(message, notification)
    }

    /** Takes the notification [warn] left about [message] out of the shade, once it no longer holds. */
    fun unwarn(context: Context, message: Int) =
        context.getSystemService(NotificationManager::class.java).cancel(message)

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private fun send(context: Context, intent: Intent): Boolean = try {
        context.startService(intent)
        true
    } catch (e: RuntimeException) {
        // IllegalStateException when the system considers us in the background. Only a start is worth saying: while a
        // take records the app is not in the background, so a stop or a pause refused had nothing left to stop.
        Log.w(TAG, "Android refused ${intent.action}", e)
        if (intent.action == ACTION_START) notify(context, R.string.error_start)
        false
    }
}
