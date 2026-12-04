package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/** How long a dragged seek bar keeps sounding after the finger stops moving. */
private const val SCRUB_SOUND_MS = 40L

/** The least time between two jumps while scrubbing; in between, the sound plays on from the last one. */
private const val SCRUB_JUMP_GAP_MS = 40L

/** How much the scrub's pitch rises per whole seek bar dragged across in a second: half an octave. */
private const val SCRUB_PITCH_RISE = 0.5f

/** The highest the scrub's pitch goes: an octave up. */
private const val SCRUB_PITCH_MAX = 2f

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
    private var scrubJumpedToMs = 0L
    private var scrubPitch = 1f
    private val scrubQuiet = Runnable { pauseMedia() }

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
     * Sounds the recording at [ms] while the seek bar is dragged, like tape under a finger: short
     * bits that fall quiet [SCRUB_SOUND_MS] after the finger stops, higher pitched the faster it
     * moves. Letting go ends it through [seekTo], which resumes or stays paused as before.
     */
    fun scrub(ms: Long) {
        val player = media ?: return
        if (!prepared) return
        if (!scrubbing) {
            if (!playing && !focus.take()) return
            scrubbing = true
            scrubPitch = 1f
        }
        val target = ms.coerceIn(0, durationMs)
        val now = SystemClock.uptimeMillis()
        val since = now - scrubJumpedAt
        try {
            if (since >= SCRUB_JUMP_GAP_MS) {
                // Seek bars per second, the same feel whatever the recording's length.
                val speed = abs(target - scrubJumpedToMs) * 1000f / since / durationMs.coerceAtLeast(1)
                val pitch = (1f + speed * SCRUB_PITCH_RISE).coerceAtMost(SCRUB_PITCH_MAX)
                scrubPitch = (scrubPitch + pitch) / 2 // eased, so it does not wobble from step to step
                scrubJumpedAt = now
                scrubJumpedToMs = target
                player.seekTo(target, MediaPlayer.SEEK_CLOSEST)
                player.playbackParams = pitched(scrubPitch) // plays it, too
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

    /** Back to playing or paused, whichever it was before the drag; [play] restores the pitch. */
    private fun endScrub() {
        scrubbing = false
        handler.removeCallbacks(scrubQuiet)
        pauseMedia()
        if (playing) {
            playing = false
            play() // on from where the finger let go, even after reaching the end mid-drag
        } else {
            focus.release()
        }
    }

    /** Normal speed at [pitch]: 1 as recorded, 2 an octave up. */
    private fun pitched(pitch: Float) = PlaybackParams().setSpeed(1f).setPitch(pitch)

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
            player.playbackParams = pitched(1f) // starts it, at the normal pitch after a scrub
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
