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
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.toBitmap

/** The side of the picture the media card shows, in px: enough for its square, small enough to pass around. */
private const val PICTURE_PX = 256

/** What the headphones' button may do: play and pause. */
private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE

/**
 * The recording open in [Player] under the headphones' button: a media session from opening to letting go, and a
 * plain notification in the shade only while it plays (Serj's pick, 4.54). No player on the lock screen: Android
 * draws one with a bar and skip buttons that do nothing here (Serj, 3.08: "I don't want this bar at all"). It only
 * mirrors [Player], which calls [show], [update] and [hide]; the button calls back into [Player]. Main thread only.
 */
internal class PlaySession(context: Context, private val play: () -> Unit, private val pause: () -> Unit) {
    private val context = context.applicationContext
    private var session: MediaSession? = null

    /** The open recording's notification, put in the shade while it plays ([update]). */
    private var notification: Notification? = null

    /**
     * The app's icon, as the media card's picture. Left empty, ColorOS drew a stand-in grey note there, and the card's
     * top clipped as it grew to its full size (Serj: "wierd clipping in the top part", 4.13).
     */
    private val picture by lazy {
        context.getDrawable(R.mipmap.ic_launcher)?.toBitmap(PICTURE_PX, PICTURE_PX)
    }

    private val callback = object : MediaSession.Callback() {
        override fun onPlay() = play()

        override fun onPause() = pause()
    }

    /** Puts [recording] under the headphones' button, paused until [update] says otherwise. */
    fun show(recording: Recording) {
        val session = this.session ?: MediaSession(context, TAG).also {
            it.setCallback(callback)
            this.session = it
        }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, recording.name)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, picture)
                .build(),
        )
        notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(recording.name)
            .setContentIntent(Recorder.openApp(context))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
        update(playing = false)
        session.isActive = true
    }

    /**
     * Playing or paused; no place in the recording, which nothing here shows. Playing, the notification holds the app
     * in the foreground ([PlaybackService]); paused, it goes.
     */
    fun update(playing: Boolean) {
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val now = PlaybackState.Builder()
            .setActions(ACTIONS)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build()
        session?.setPlaybackState(now)
        val service = Intent(context, PlaybackService::class.java)
        if (!playing) {
            context.stopService(service)
            return
        }
        // Mostly from a tap in the app, so Android lets it start; should the app be out of view, it plays on without
        // the notification rather than closing.
        try {
            context.startService(service.putExtra(EXTRA_NOTIFICATION, notification ?: return))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "notification not started", e)
        }
    }

    /** Takes the notification away and gives the headphones' button back to other apps. */
    fun hide() {
        session?.release()
        session = null
        notification = null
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
 * Holds [PlaySession]'s notification in the foreground while a recording plays, so it plays on with the screen off:
 * Android freezes an app in the background otherwise. Started again each time playback starts.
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
