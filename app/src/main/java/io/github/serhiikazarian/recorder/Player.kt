package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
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

    /** Playback speed, 1 = normal: the held recording's alone, normal for the next ([PlayRules.speedOnTurn]). */
    var speed by mutableFloatStateOf(1f)
        private set

    private var media: MediaPlayer? = null
    private var prepared = false

    /** Where playback pauses by itself, for the trim preview; null to play on. */
    private var stopAtMs: Long? = null

    /** Where a looped trim preview starts again on reaching [stopAtMs]: the start handle. */
    private var loopFromMs = 0L
    private val handler = Handler(Looper.getMainLooper())

    /** The screen is out of view: a recording left paused is then let go after [IDLE_CLOSE_MS] ([watchIdle]). */
    private var away = false
    private val closeIdle = Runnable { if (!playing) close() }
    private val stopCheck = Runnable { scheduleStop() }

    /** The step of the dip under a speed change ([PlayRules.dipVolume]). */
    private var dipStep = 0
    private val dipNext = Runnable { dip() }

    /** True while the seek bar is dragged; see [hold]. */
    private var held = false

    /** True from [seekTo] until the phone has moved there: meanwhile it reads the old place, so it is not read. */
    private var seeking = false

    /** A call or another player taking the sound, or the headphones coming out, pauses playback. */
    private val focus = AudioFocus(this.context) { pause() }

    /** The open recording under the headphones' button; told of play and pause. */
    private val session = PlaySession(this.context, play = { play() }, pause = { pause() })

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

    /** Whether the phone's player repeats the current recording by itself ([PlayRules.repeats]). */
    private fun loops() = PlayRules.repeats(currentId in looped, previewing = stopAtMs != null)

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
        val target = PlayRules.seekTarget(ms, prepared, durationMs)
        positionMs = target
        if (prepared) {
            seeking = true
            media?.seekTo(target, MediaPlayer.SEEK_CLOSEST)
        }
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
        val from = speed
        speed = nextSpeed(speed)
        if (playing && PlayRules.rebuildsOnSpeed(from, speed)) {
            dipStep = 0
            handler.removeCallbacks(dipNext)
            dip()
        } else {
            applySpeed()
        }
    }

    /** One step of the dip under a speed change, which sets the speed once playback is quiet. */
    private fun dip() {
        val player = media ?: return
        val volume = PlayRules.dipVolume(dipStep)
        player.setVolume(volume ?: 1f, volume ?: 1f)
        if (PlayRules.speedsAt(dipStep++)) applySpeed()
        if (volume != null) handler.postDelayed(dipNext, DIP_STEP_MS)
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
        if (!prepared || !playing || seeking) return
        positionMs = player.currentPosition.toLong()
        if (PlayRules.playedToEnd(positionMs, durationMs, loops(), previewing = stopAtMs != null)) close()
    }

    fun pause() {
        if (!playing) return
        try {
            media?.let {
                it.pause()
                if (!seeking) positionMs = it.currentPosition.toLong()
            }
        } catch (e: IllegalStateException) {
            // already stopped
        }
        playing = false
        handler.removeCallbacks(stopCheck)
        focus.release()
        session.update(playing = false)
        watchIdle()
    }

    /** The screen came into view, or went out of it ([shown]). */
    fun inView(shown: Boolean) {
        away = !shown
        watchIdle()
    }

    /**
     * A recording left paused out of view is let go after a while, with its notification and the service it keeps,
     * rather than staying for days. In view it stays open as long as it is shown.
     */
    private fun watchIdle() {
        handler.removeCallbacks(closeIdle)
        if (away && !playing && currentId != null) handler.postDelayed(closeIdle, IDLE_CLOSE_MS)
    }

    /** Lets go of the recording, played to its end or put away: the row folds, and the speed is normal again. */
    fun close() {
        release()
        session.hide()
        speed = PlayRules.speedOnTurn(speed, held = currentId, next = null)
        currentId = null
        // stopAtMs stays: it belongs to the open Trim window, which clears it when it closes.
        positionMs = 0
        durationMs = 0
    }

    private fun play() {
        val player = media ?: return
        if (!prepared) return
        if (!focus.take()) {
            // A call holds the sound: said, rather than an open card that plays nothing.
            Recorder.notify(context, R.string.error_play_refused)
            return
        }
        try {
            player.start()
        } catch (e: IllegalStateException) {
            fail()
            return
        }
        playing = true
        applySpeed()
        session.update(playing = true)
        watchIdle()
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
     * playback will be there ([PlayRules.atWindowEnd]).
     */
    private fun scheduleStop() {
        handler.removeCallbacks(stopCheck)
        val until = stopAtMs ?: return
        val player = media ?: return
        if (!prepared || !playing) return
        val at = player.currentPosition.toLong()
        val check = PlayRules.atWindowEnd(at, until, loopFromMs, looped = currentId in looped, speed)
        check.turnToMs?.let {
            // Until the phone is there it reads the window's end, which would flick the time back ([tick]).
            seeking = true
            player.seekTo(it, MediaPlayer.SEEK_CLOSEST)
            positionMs = it
        }
        val wait = check.waitMs
        if (wait == null) pause() else handler.postDelayed(stopCheck, wait)
    }

    /**
     * The card opens at once; the file itself is opened on [files], since that can hold a slow or busy phone
     * for a moment. Until it is ready ([prepared]) a seek is only kept, and play waits.
     */
    private fun open(recording: Recording) {
        release()
        speed = PlayRules.speedOnTurn(speed, held = currentId, next = recording.id)
        currentId = recording.id
        durationMs = recording.durationMs
        positionMs = 0
        session.show(recording)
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
        player.setOnSeekCompleteListener { if (media === it) seeking = false }
        // Not called while looping.
        player.setOnCompletionListener { close() }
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
            it.setOnSeekCompleteListener(null)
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
        seeking = false
        handler.removeCallbacks(stopCheck)
        handler.removeCallbacks(dipNext)
        handler.removeCallbacks(closeIdle)
        focus.release()
    }
}

/**
 * Where recordings are opened and their players closed, one at a time and in the order asked, off the main
 * thread: a player is always closed before the next one opens, so two are never heard together.
 */
private val files = Executors.newSingleThreadExecutor { task -> Thread(task, "player").apply { isDaemon = true } }

private const val TAG = "Player"

/** How long a recording left paused out of view stays open ([Player.inView]). */
private const val IDLE_CLOSE_MS = 10 * 60 * 1000L
