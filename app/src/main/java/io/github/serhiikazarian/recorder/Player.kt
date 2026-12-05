package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/**
 * Plays one recording at a time for listening; an overdub's backing is [BackingTrack], in the
 * recording service. All calls on the main thread; only opening a file and closing a player happen off it
 * ([files]). Holds only the application context, so it can safely outlive any screen.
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

    /**
     * Recordings that play on repeat, by MediaStore id, which survives renaming.
     * Kept only in memory, so closing the app turns every loop off.
     */
    var looped by mutableStateOf(emptySet<Long>())
        private set

    /** Playback speed, 1 = normal; kept for every recording until one plays to its end unlooped. */
    var speed by mutableFloatStateOf(1f)
        private set

    private var media: MediaPlayer? = null
    private var prepared = false

    /** Where playback pauses by itself, for the trim preview; null to play on. */
    private var stopAtMs: Long? = null

    /** Where a looped trim preview starts again on reaching [stopAtMs]: the start handle. */
    private var loopFromMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val stopCheck = Runnable { scheduleStop() }

    /** True while the seek bar is dragged; see [hold]. */
    private var held = false

    /** A call or another player taking the sound, or the headphones coming out, pauses playback. */
    private val focus = AudioFocus(this.context) { pause() }

    fun toggle(recording: Recording) {
        if (currentId == recording.id && media != null) {
            if (playing) pause() else play()
        } else {
            open(recording)
        }
    }

    fun toggleLoop(recording: Recording) {
        val on = recording.id !in looped
        looped = if (on) looped + recording.id else looped - recording.id
        if (currentId == recording.id) applyLoop()
    }

    /** Once the file has opened: while it is still opening the player is left alone, and gets this as it opens. */
    private fun applyLoop() {
        if (prepared) media?.isLooping = loops()
    }

    /**
     * Whether the current recording should repeat. Never during the trim preview: a loop could
     * jump back to the start before the stop at the end handle is checked, and play on. There [scheduleStop] loops.
     */
    private fun loops() = currentId in looped && stopAtMs == null

    /** Plays [recording] from [ms], opening it first if it is not the current one. */
    fun playFrom(recording: Recording, ms: Long) {
        if (currentId != recording.id || media == null) open(recording)
        seekTo(ms)
        play()
    }

    /**
     * Before the file has opened, the position is kept and applied once it has: only then is
     * the length certain, so only then is the position held to it.
     */
    fun seekTo(ms: Long) {
        val target = if (prepared) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)
        positionMs = target
        if (prepared) media?.seekTo(target, MediaPlayer.SEEK_CLOSEST)
        if (held) {
            held = false
            if (playing) media?.start()
        }
        scheduleStop()
    }

    /**
     * Quiets playback while the seek bar is dragged, so only the scrub sound is heard; [seekTo] on
     * letting go plays on. One call into the player per drag, so the drag stays smooth.
     */
    fun hold() {
        if (held || !playing || !prepared) return
        held = true
        media?.pause()
    }

    /** Steps to the next speed in [SPEEDS]; heard at once if playing, else from the next play. */
    fun cycleSpeed() {
        speed = nextSpeed(speed)
        applySpeed()
    }

    /**
     * Playback keeps to [window] (the trim's handles): on reaching its end, to the millisecond, it pauses, or, if
     * the recording is looped, starts again at its start. Null plays on to the end.
     */
    fun stopAt(window: LongRange?) {
        stopAtMs = window?.last
        loopFromMs = window?.first ?: 0L
        applyLoop()
        scheduleStop()
    }

    /**
     * Refreshes [positionMs]; the UI calls this while something is playing. A recording read at its end is let go
     * of here, unless it loops or the trim preview stops it: the phone's own word that it ended can come late at
     * speeds other than 1×, and the card waited on it (Serj: "stutters for a second").
     */
    fun tick() {
        val player = media ?: return
        if (!prepared || !playing) return
        positionMs = player.currentPosition.toLong()
        if (durationMs > 0 && positionMs >= durationMs && !loops() && stopAtMs == null) finish()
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
        focus.release()
    }

    fun close() {
        release()
        currentId = null
        // stopAtMs stays: it belongs to the open Trim window, which clears it when it closes.
        positionMs = 0
        durationMs = 0
    }

    private fun play() {
        val player = media ?: return
        if (!prepared) return
        if (!focus.take()) return
        try {
            player.start()
        } catch (e: IllegalStateException) {
            fail()
            return
        }
        playing = true
        applySpeed()
    }

    /** Only while playing: setting a speed on a paused MediaPlayer starts it. */
    private fun applySpeed() {
        val player = media ?: return
        if (!prepared || !playing || held) return
        try {
            player.playbackParams = player.playbackParams.setSpeed(speed)
        } catch (e: RuntimeException) {
            Log.w(TAG, "speed $speed refused", e)
        }
        scheduleStop()
    }

    /**
     * At [stopAtMs], pauses, or for a looped recording starts again at [loopFromMs]; otherwise checks again just when
     * playback will be there. After the turn it waits the whole window rather than read the position, which the
     * phone may not have moved yet.
     */
    private fun scheduleStop() {
        handler.removeCallbacks(stopCheck)
        val until = stopAtMs ?: return
        val player = media ?: return
        if (!prepared || !playing) return
        var left = until - player.currentPosition
        if (left <= 0 && currentId in looped) {
            player.seekTo(loopFromMs, MediaPlayer.SEEK_CLOSEST)
            positionMs = loopFromMs
            left = until - loopFromMs
        }
        if (left <= 0) pause() else handler.postDelayed(stopCheck, (left / speed).toLong().coerceAtLeast(1))
    }

    /**
     * The card opens at once; the file itself is opened on [files], since that can hold a slow or busy phone
     * for a moment. Until it is ready ([prepared]) a seek is only kept, and play waits.
     */
    private fun open(recording: Recording) {
        release()
        currentId = recording.id
        durationMs = recording.durationMs
        positionMs = 0
        val player = MediaPlayer()
        media = player
        player.setOnPreparedListener {
            if (media !== it) return@setOnPreparedListener
            prepared = true
            durationMs = it.duration.toLong().coerceAtLeast(0) // -1 when the file does not say
            // Loop may have been switched, or the trim preview begun, while the file was still opening.
            it.isLooping = loops()
            // The slider may have been dragged while the file was still opening.
            if (positionMs > 0) {
                positionMs = positionMs.coerceAtMost(durationMs)
                it.seekTo(positionMs, MediaPlayer.SEEK_CLOSEST)
            }
            play()
        }
        // Not called while looping.
        player.setOnCompletionListener { finish() }
        player.setOnErrorListener { _, _, _ ->
            fail()
            true
        }
        files.execute {
            try {
                player.setAudioAttributes(AudioFocus.ATTRIBUTES)
                player.setDataSource(context, recording.uri)
                player.prepareAsync()
            } catch (e: Exception) {
                // Unless it has been closed or another opened meanwhile.
                handler.post { if (media === player) fail() }
            }
        }
    }

    /**
     * Played to its end: the row lets go of the recording, and the next play starts at normal speed; a looped one
     * (ending only in a trim preview) keeps it.
     */
    private fun finish() {
        if (currentId !in looped) speed = 1f
        close()
    }

    private fun fail() {
        close()
        Recorder.notify(context, R.string.error_play)
    }

    /**
     * Lets go of the player: quiet at once, then closed on [files], after anything still opening there, since
     * closing one can hold a slow or busy phone for a moment too.
     */
    private fun release() {
        media?.let {
            it.setOnPreparedListener(null)
            it.setOnCompletionListener(null)
            it.setOnErrorListener(null)
            if (playing) {
                try {
                    it.pause()
                } catch (e: IllegalStateException) {
                    // already stopped
                }
            }
            files.execute(it::release)
        }
        media = null
        prepared = false
        playing = false
        held = false
        handler.removeCallbacks(stopCheck)
        focus.release()
    }
}

/**
 * Where recordings are opened and their players closed, one at a time and in the order asked, off the main
 * thread: a player is always closed before the next one opens, so two are never heard together.
 */
private val files = Executors.newSingleThreadExecutor { task -> Thread(task, "player").apply { isDaemon = true } }

private const val TAG = "Player"
