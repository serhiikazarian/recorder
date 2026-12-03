package io.github.serhiikazarian.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * The speaker, held while something of ours plays out loud: Android's audio focus, plus a watch
 * on headphones being unplugged. [onLost] is called when another app takes the sound (a call,
 * another player) or the headphones come out, so the caller stops rather than carry on out loud.
 * A short "may duck" loss (a navigation prompt, a chime) is ducked by Android itself and ignored.
 * Shared by [Player] and [BackingTrack]. Main thread only.
 */
internal class AudioFocus(context: Context, private val onLost: () -> Unit) {

    private val context = context.applicationContext
    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRIBUTES)
        .setOnAudioFocusChangeListener(
            { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onLost()
                }
            },
            Handler(Looper.getMainLooper()), // the callers' state belongs to the main thread
        )
        .build()

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLost()
    }
    private var noisyRegistered = false

    /** Takes the speaker before playing; false if Android will not give it (a call, say). */
    fun take(): Boolean {
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        watchNoisy(true)
        return true
    }

    /** Gives the speaker back to other apps while nothing plays. Safe to call when not held. */
    fun release() {
        watchNoisy(false)
        audioManager.abandonAudioFocusRequest(request)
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

    companion object {
        /** How recordings are played: as media, so the media volume controls them. */
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
