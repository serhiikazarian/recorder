package io.github.serhiikazarian.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * The recording an overdub plays quietly underneath the new one. Owned by [RecordingService], so
 * it carries on with the recording when the app is left, swiped away or the screen locks, and
 * pauses, resumes and ends with it. Main thread only.
 *
 * Opens and prepares [uri] at once, so it can start in step with the recorder; throws if it cannot.
 * [onInterrupted] is called when it stops on its own: another app took the sound, the headphones
 * came out, or the file failed. Reaching the end is not an interruption: the recording carries on.
 */
class BackingTrack(context: Context, uri: Uri, loop: Boolean, private val onInterrupted: () -> Unit) {

    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(
            { change ->
                // A short "may duck" loss (a navigation prompt, a chime) is ducked by Android itself.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    interrupt()
                }
            },
            handler,
        )
        .build()

    /** Headphones unplugged or Bluetooth gone: stop rather than carry on out loud. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = interrupt()
    }
    private var noisyRegistered = false

    /** Null once it has played to the end or failed: the recording then goes on alone. */
    private var media: MediaPlayer?
    private var playing = false

    init {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(this.context, uri)
            player.isLooping = loop
            player.setVolume(VOLUME, VOLUME)
            player.setOnCompletionListener { release() }
            player.setOnErrorListener { _, _, _ ->
                release()
                onInterrupted()
                true
            }
            player.prepare() // a local file: quick
        } catch (e: Exception) {
            player.release()
            throw e
        }
        media = player
    }

    /** Starts or resumes playing; false if Android would not give it the sound (a call, say). */
    fun play(): Boolean {
        val player = media ?: return true
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        player.start()
        playing = true
        watchNoisy(true)
        return true
    }

    fun pause() {
        if (playing) media?.pause()
        playing = false
        letGo()
    }

    fun release() {
        media?.release()
        media = null
        playing = false
        letGo()
    }

    /** Paused from outside; the recording pauses with it and can resume both. */
    private fun interrupt() {
        if (!playing) return
        pause()
        onInterrupted()
    }

    /** Gives the sound back to other apps while nothing plays. */
    private fun letGo() {
        watchNoisy(false)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private fun watchNoisy(on: Boolean) {
        if (on == noisyRegistered) return
        if (on) {
            ContextCompat.registerReceiver(
                context,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            context.unregisterReceiver(noisyReceiver)
        }
        noisyRegistered = on
    }

    private companion object {
        /** About a third as loud: the backing stays audible without drowning the new part. */
        const val VOLUME = 0.3f
    }
}
