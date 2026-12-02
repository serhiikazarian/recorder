package io.github.serhiikazarian.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * Plays one recording at a time. All calls on the main thread.
 * Holds only the application context, so it can safely outlive any screen.
 */
class Player(context: Context) {

    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var currentId by mutableStateOf<Long?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    /** Recordings that play on repeat, by MediaStore id, which survives renaming. */
    var looped by mutableStateOf(loadLooped())
        private set

    private var media: MediaPlayer? = null
    private var prepared = false

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(
            { change -> if (change < 0) pause() }, // any kind of loss: a call, another player
            Handler(Looper.getMainLooper()), // the state below belongs to the main thread
        )
        .build()

    /** Headphones unplugged or Bluetooth gone: pause rather than carry on out loud. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }
    private var noisyRegistered = false

    fun toggle(recording: Recording) {
        if (currentId == recording.id && media != null) {
            if (playing) pause() else play()
        } else {
            open(recording)
        }
    }

    fun toggleLoop(recording: Recording) {
        val on = recording.id !in looped
        saveLooped(if (on) looped + recording.id else looped - recording.id)
        if (currentId == recording.id) media?.isLooping = on
    }

    /** Called once recordings are gone, so their ids do not linger. */
    fun forgetLoops(ids: Collection<Long>) {
        if (looped.any { it in ids }) saveLooped(looped - ids)
    }

    /** Before the file has opened, the position is kept and applied once it has. */
    fun seekTo(ms: Long) {
        val target = ms.coerceIn(0, durationMs.coerceAtLeast(0))
        positionMs = target
        if (prepared) media?.seekTo(target, MediaPlayer.SEEK_CLOSEST)
    }

    /** Refreshes [positionMs]; the UI calls this while something is playing. */
    fun tick() {
        if (prepared && playing) positionMs = media?.currentPosition?.toLong() ?: positionMs
    }

    fun pause() {
        if (!playing) return
        try {
            media?.pause()
        } catch (e: IllegalStateException) {
            // already stopped
        }
        playing = false
        watchNoisy(false)
        // Let other apps' audio have the speaker back while this one waits.
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun close() {
        release()
        currentId = null
        positionMs = 0
        durationMs = 0
    }

    private fun play() {
        val player = media ?: return
        if (!prepared) return
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        try {
            player.start()
        } catch (e: IllegalStateException) {
            fail()
            return
        }
        playing = true
        watchNoisy(true)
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

    private fun open(recording: Recording) {
        release()
        currentId = recording.id
        durationMs = recording.durationMs
        positionMs = 0
        val player = MediaPlayer()
        media = player
        try {
            player.setAudioAttributes(attributes)
            player.isLooping = recording.id in looped
            player.setDataSource(context, recording.uri)
            player.setOnPreparedListener {
                if (media !== it) return@setOnPreparedListener
                prepared = true
                durationMs = it.duration.toLong()
                // The slider may have been dragged while the file was still opening.
                if (positionMs > 0) it.seekTo(positionMs.coerceAtMost(durationMs), MediaPlayer.SEEK_CLOSEST)
                play()
            }
            player.setOnCompletionListener {
                playing = false
                positionMs = 0
                it.seekTo(0)
                watchNoisy(false)
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
            player.setOnErrorListener { _, _, _ ->
                fail()
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            fail()
        }
    }

    private fun loadLooped(): Set<Long> =
        prefs.getStringSet(KEY_LOOPED, null).orEmpty().mapNotNullTo(HashSet()) { it.toLongOrNull() }

    private fun saveLooped(ids: Set<Long>) {
        looped = ids
        prefs.edit().putStringSet(KEY_LOOPED, ids.mapTo(HashSet()) { it.toString() }).apply()
    }

    private fun fail() {
        close()
        Recorder.notify(context, R.string.error_play)
    }

    private fun release() {
        media?.let {
            it.setOnPreparedListener(null)
            it.setOnCompletionListener(null)
            it.setOnErrorListener(null)
            it.release()
        }
        media = null
        prepared = false
        playing = false
        watchNoisy(false)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private companion object {
        const val PREFS = "playback"
        const val KEY_LOOPED = "looped"
    }
}
