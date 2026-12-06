package io.github.serhiikazarian.recorder

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat

/** What the lock screen and the headphones' button may do: play, pause, and move along the bar. */
private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
    PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO

/**
 * The recording open in [Player] on the lock screen, in the shade and under the headphones' button: a media
 * session and its notification, from opening to letting go, playing or paused. It only mirrors [Player], which
 * calls [show], [update] and [hide]; its buttons call back into [Player]. Main thread only.
 */
internal class PlaySession(
    context: Context,
    private val play: () -> Unit,
    private val pause: () -> Unit,
    private val seek: (Long) -> Unit,
) {
    private val context = context.applicationContext
    private var session: MediaSession? = null

    private val callback = object : MediaSession.Callback() {
        override fun onPlay() = play()

        override fun onPause() = pause()

        override fun onSeekTo(pos: Long) = seek(pos)
    }

    /** Puts [recording] on the lock screen, paused at its start until [update] says otherwise. */
    fun show(recording: Recording) {
        val session = this.session ?: MediaSession(context, TAG).also {
            it.setCallback(callback)
            this.session = it
        }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, recording.name)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, recording.durationMs)
                .build(),
        )
        update(playing = false, positionMs = 0, speed = 1f)
        session.isActive = true
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(recording.name)
            .setContentIntent(Recorder.openApp(context))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()
        // Only ever from a tap in the app, so Android lets it start.
        context.startService(Intent(context, PlaybackService::class.java).putExtra(EXTRA_NOTIFICATION, notification))
    }

    /** Where playback stands; the lock screen's bar runs on from [positionMs] at [speed] while [playing]. */
    fun update(playing: Boolean, positionMs: Long, speed: Float) {
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val now = PlaybackState.Builder().setActions(ACTIONS).setState(state, positionMs, speed).build()
        session?.setPlaybackState(now)
    }

    /** Takes it off the lock screen and gives the headphones' button back to other apps. */
    fun hide() {
        session?.release()
        session = null
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    companion object {
        const val CHANNEL_ID = "playback"
        const val EXTRA_NOTIFICATION = "notification"
        const val NOTIFICATION_ID = 2
        const val TAG = "PlaySession"
    }
}

/**
 * Holds [PlaySession]'s notification in the foreground while a recording is open, so its buttons answer with the
 * screen off: Android freezes an app in the background otherwise. Started again for each recording opened.
 */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = intent?.let {
            IntentCompat.getParcelableExtra(it, PlaySession.EXTRA_NOTIFICATION, Notification::class.java)
        } ?: return START_NOT_STICKY
        try {
            ServiceCompat.startForeground(
                this,
                PlaySession.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } catch (e: IllegalStateException) {
            // The app went to the background before this ran: playback goes on, only the controls are missing.
            Log.w(PlaySession.TAG, "not in the foreground", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
