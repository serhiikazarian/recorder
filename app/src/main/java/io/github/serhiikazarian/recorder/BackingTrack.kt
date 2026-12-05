package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri

/**
 * The recording an overdub plays underneath the new one. Owned by [RecordingService], so
 * it carries on with the recording when the app is left, swiped away or the screen locks, and
 * pauses, resumes and ends with it. Main thread only.
 *
 * Opens and prepares [uri] at once, so it can start in step with the recorder; throws if it cannot.
 * [onInterrupted] is called when it stops on its own: another app took the sound, the headphones
 * came out, or the file failed. Reaching the end is not an interruption: the recording carries on.
 */
class BackingTrack(context: Context, uri: Uri, loop: Boolean, private val onInterrupted: () -> Unit) {

    /** Another app taking the sound or the headphones coming out pauses it, and the recording with it. */
    private val focus = AudioFocus(context) { interrupt() }

    /** Null once it has played to the end or failed: the recording then goes on alone. */
    private var media: MediaPlayer?
    private var playing = false

    init {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(AudioFocus.ATTRIBUTES)
            player.setDataSource(context, uri)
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
        if (!focus.take()) return false
        player.start()
        playing = true
        return true
    }

    fun pause() {
        if (playing) media?.pause()
        playing = false
        focus.release()
    }

    fun release() {
        media?.release()
        media = null
        playing = false
        focus.release()
    }

    /**
     * Where the backing was, in µs, when it was heard at [nanoTime] ([System.nanoTime]'s clock): the player's own
     * account, which knows how late the speaker sounds. Null while it does not play, or cannot tell yet.
     */
    fun heardAt(nanoTime: Long): Long? {
        if (!playing) return null
        val stamp = media?.timestamp ?: return null
        if (stamp.mediaClockRate == 0f) return null
        val sinceUs = (nanoTime - stamp.anchorSystemNanoTime) / 1000
        return stamp.anchorMediaTimeUs + (sinceUs * stamp.mediaClockRate).toLong()
    }

    /** Paused from outside; the recording pauses with it and can resume both. */
    private fun interrupt() {
        if (!playing) return
        pause()
        onInterrupted()
    }

    private companion object {
        /**
         * Four fifths as loud (-2 dB), to play or sing along to (Serj, 2.61). The microphone hears some of it too, in
         * step with the backing mixed in afterwards (Mixdown), so it only colours it a little; headphones keep it out.
         */
        const val VOLUME = 0.8f
    }
}
