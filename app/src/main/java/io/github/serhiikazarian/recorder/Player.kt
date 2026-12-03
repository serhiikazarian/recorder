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
 * Plays one recording at a time, either for listening or as the backing of an overdub.
 * While it backs an overdub ([backingId] set), the listening calls ([toggle], [playFrom],
 * [seekTo], [stopListening]) are ignored: only the overdub may start, pause or end it.
 * All calls on the main thread. Holds only the application context, so it can safely outlive any screen.
 */
class Player(context: Context) {

    private val context = context.applicationContext

    var currentId by mutableStateOf<Long?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    /** The recording playing quietly under a new one being recorded; null while listening or idle. */
    var backingId by mutableStateOf<Long?>(null)
        private set

    /** Called when the backing stops on its own (another app took the sound, headphones out, an error). */
    var onBackingInterrupted: () -> Unit = {}

    /**
     * Recordings that play on repeat, by MediaStore id, which survives renaming.
     * Kept only in memory, so closing the app turns every loop off.
     */
    var looped by mutableStateOf(emptySet<Long>())
        private set

    private var media: MediaPlayer? = null
    private var prepared = false

    /** Where playback pauses by itself, for the trim preview; null to play on. */
    private var stopAtMs: Long? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopCheck = Runnable { scheduleStop() }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(
            { change ->
                // A call or another player takes the sound. A short "may duck" loss (a navigation
                // prompt, a chime) is ducked by Android itself, so playback, and an overdub, carry on.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    interrupt()
                }
            },
            handler, // the state below belongs to the main thread
        )
        .build()

    /** Headphones unplugged or Bluetooth gone: pause rather than carry on out loud. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = interrupt()
    }
    private var noisyRegistered = false

    fun toggle(recording: Recording) {
        if (backingId != null) return
        if (currentId == recording.id && media != null) {
            if (playing) pause() else play()
        } else {
            open(recording)
        }
    }

    fun toggleLoop(recording: Recording) {
        val on = recording.id !in looped
        looped = if (on) looped + recording.id else looped - recording.id
        if (currentId == recording.id) media?.isLooping = on
    }

    /** Plays [recording] from [ms], opening it first if it is not the current one. */
    fun playFrom(recording: Recording, ms: Long) {
        if (backingId != null) return
        if (currentId != recording.id || media == null) open(recording)
        seekTo(ms)
        play()
    }

    /**
     * Before the file has opened, the position is kept and applied once it has: only then is
     * the length certain, so only then is the position held to it.
     */
    fun seekTo(ms: Long) {
        if (backingId != null) return
        val target = if (prepared) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)
        positionMs = target
        if (prepared) media?.seekTo(target, MediaPlayer.SEEK_CLOSEST)
        scheduleStop()
    }

    /** Playback pauses by itself on reaching [ms], to the millisecond; null plays on to the end. */
    fun stopAt(ms: Long?) {
        stopAtMs = ms
        scheduleStop()
    }

    /** Refreshes [positionMs]; the UI calls this while something is playing. */
    fun tick() {
        if (prepared && playing) positionMs = media?.currentPosition?.toLong() ?: positionMs
    }

    /** Plays [recording] from the start as the backing of an overdub, quietly enough to record over. */
    fun overdub(recording: Recording) {
        open(recording, backing = true)
        media?.setVolume(OVERDUB_VOLUME, OVERDUB_VOLUME)
    }

    fun resume() {
        if (!playing) play()
    }

    fun pause() {
        if (!playing) return
        try {
            media?.let {
                it.pause()
                positionMs = it.currentPosition.toLong()
            }
        } catch (e: IllegalStateException) {
            // already stopped
        }
        playing = false
        handler.removeCallbacks(stopCheck)
        watchNoisy(false)
        // Let other apps' audio have the speaker back while this one waits.
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    /** Ends listening; a backing is left alone, as only its overdub may end it. */
    fun stopListening() {
        if (backingId == null) close()
    }

    /** Ends whatever is playing, backing included. */
    fun close() {
        release()
        currentId = null
        backingId = null
        stopAtMs = null
        positionMs = 0
        durationMs = 0
    }

    /** Paused from outside the app. A backing that stops this way stops its overdub too. */
    private fun interrupt() {
        val wasBacking = playing && backingId != null
        pause()
        if (wasBacking) onBackingInterrupted()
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
        scheduleStop()
    }

    /** Pauses at [stopAtMs] if playback has reached it, or checks again just when it will. */
    private fun scheduleStop() {
        handler.removeCallbacks(stopCheck)
        val until = stopAtMs ?: return
        val player = media ?: return
        if (!prepared || !playing) return
        val left = until - player.currentPosition
        if (left <= 0) pause() else handler.postDelayed(stopCheck, left)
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

    /**
     * With [backing], [backingId] is set before the file is touched, so a file that fails to open
     * at once still reports a backing that stopped (see [fail]).
     */
    private fun open(recording: Recording, backing: Boolean = false) {
        release()
        currentId = recording.id
        backingId = if (backing) recording.id else null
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
                durationMs = it.duration.toLong().coerceAtLeast(0) // -1 when the file does not say
                // The slider may have been dragged while the file was still opening.
                if (positionMs > 0) {
                    positionMs = positionMs.coerceAtMost(durationMs)
                    it.seekTo(positionMs, MediaPlayer.SEEK_CLOSEST)
                }
                play()
            }
            // Not called while looping. Otherwise the row lets go of the finished recording.
            player.setOnCompletionListener { close() }
            player.setOnErrorListener { _, _, _ ->
                fail()
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            fail()
        }
    }

    private fun fail() {
        val wasBacking = backingId != null
        close()
        Recorder.notify(context, R.string.error_play)
        if (wasBacking) onBackingInterrupted()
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
        handler.removeCallbacks(stopCheck)
        watchNoisy(false)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private companion object {
        /** About a third as loud: the backing stays audible without drowning the new part. */
        const val OVERDUB_VOLUME = 0.3f
    }
}
