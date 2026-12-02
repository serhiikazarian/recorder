package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Plays one recording at a time. All calls on the main thread. */
class Player(private val context: Context) {

    var currentId by mutableStateOf<Long?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    private var media: MediaPlayer? = null
    private var prepared = false

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change < 0) pause() // any kind of loss: a call, another player
        }
        .build()

    fun toggle(recording: Recording) {
        if (currentId == recording.id && media != null) {
            if (playing) pause() else play()
        } else {
            open(recording)
        }
    }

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
        player.start()
        playing = true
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
            player.setDataSource(context, recording.uri)
            player.setOnPreparedListener {
                if (media !== it) return@setOnPreparedListener
                prepared = true
                durationMs = it.duration.toLong()
                play()
            }
            player.setOnCompletionListener {
                playing = false
                positionMs = 0
                it.seekTo(0)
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
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
