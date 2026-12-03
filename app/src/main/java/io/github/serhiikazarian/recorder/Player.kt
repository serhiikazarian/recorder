package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How long a dragged seek bar keeps sounding after the finger stops moving. */
private const val SCRUB_SOUND_MS = 90L

/** The least time between two jumps while scrubbing; in between, the sound plays on from the last one. */
private const val SCRUB_JUMP_GAP_MS = 50L

/**
 * Plays one recording at a time for listening; an overdub's backing is [BackingTrack], in the
 * recording service. All calls on the main thread. Holds only the application context, so it can
 * safely outlive any screen.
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

    private var media: MediaPlayer? = null
    private var prepared = false

    /** Where playback pauses by itself, for the trim preview; null to play on. */
    private var stopAtMs: Long? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopCheck = Runnable { scheduleStop() }

    /** True while the seek bar is being dragged; see [scrub]. */
    private var scrubbing = false
    private var scrubJumpedAt = 0L
    private val scrubQuiet = Runnable { if (!playing) pauseMedia() }

    /** A call or another player taking the sound, or the headphones coming out, pauses playback. */
    private val focus = AudioFocus(this.context) {
        if (scrubbing) endScrub()
        pause()
    }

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
        if (currentId == recording.id) media?.isLooping = on
    }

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
        if (scrubbing) endScrub()
        scheduleStop()
    }

    /**
     * Sounds the recording at [ms] while the seek bar is dragged, like tape under a finger: it
     * jumps there and plays, falling quiet [SCRUB_SOUND_MS] after the finger stops if it was
     * paused. Letting go ends it through [seekTo], which resumes or stays paused as before.
     */
    fun scrub(ms: Long) {
        val player = media ?: return
        if (!prepared) return
        if (!scrubbing) {
            if (!playing && !focus.take()) return
            scrubbing = true
        }
        val now = SystemClock.uptimeMillis()
        try {
            if (now - scrubJumpedAt >= SCRUB_JUMP_GAP_MS) {
                scrubJumpedAt = now
                player.seekTo(ms.coerceIn(0, durationMs), MediaPlayer.SEEK_CLOSEST)
            }
            if (!player.isPlaying) player.start()
        } catch (e: IllegalStateException) {
            return // released meanwhile
        }
        handler.removeCallbacks(scrubQuiet)
        handler.postDelayed(scrubQuiet, SCRUB_SOUND_MS)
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
        stopAtMs = null
        positionMs = 0
        durationMs = 0
    }

    /** Back to playing or paused, whichever it was before the drag. */
    private fun endScrub() {
        scrubbing = false
        handler.removeCallbacks(scrubQuiet)
        if (playing) {
            try {
                media?.start() // after reaching the end mid-drag, this plays on from where it was let go
            } catch (e: IllegalStateException) {
                fail()
            }
        } else {
            pauseMedia()
            focus.release()
        }
    }

    private fun pauseMedia() {
        try {
            media?.pause()
        } catch (e: IllegalStateException) {
            // already stopped
        }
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

    private fun open(recording: Recording) {
        release()
        currentId = recording.id
        durationMs = recording.durationMs
        positionMs = 0
        val player = MediaPlayer()
        media = player
        try {
            player.setAudioAttributes(AudioFocus.ATTRIBUTES)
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
            // Not called while looping. Otherwise the row lets go of the finished recording,
            // unless the end was reached by dragging the seek bar there.
            player.setOnCompletionListener { if (!scrubbing) close() }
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
        scrubbing = false
        handler.removeCallbacks(stopCheck)
        handler.removeCallbacks(scrubQuiet)
        focus.release()
    }
}
