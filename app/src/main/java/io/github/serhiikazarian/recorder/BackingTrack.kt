package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import kotlin.math.pow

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

    private val audio = context.getSystemService(AudioManager::class.java)

    /** The phone's music volume, in dB as the speaker rates it, last told ([playAt]). */
    private var phoneDb = CEILING_DB

    /** Null once it has played to the end or failed: the recording then goes on alone. */
    private var media: MediaPlayer?
    private var playing = false

    init {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(AudioFocus.ATTRIBUTES)
            player.setDataSource(context, uri)
            player.isLooping = loop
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
        // The sound may have moved since: headphones out while paused.
        level()
        player.start()
        playing = true
        return true
    }

    /**
     * Plays it at the phone's music volume [db], in dB as the speaker rates it, yet on the speaker no louder than
     * [CEILING_DB]. How loud, in dB, the speaker plays it.
     */
    fun playAt(db: Float): Float {
        phoneDb = db
        return level()
    }

    /** Whether it plays on the phone's speaker, where the microphone hears it; not in headphones. */
    private fun onSpeaker(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in HEADPHONES }

    /** Sets the player's gain for [phoneDb] where it plays now; how loud, in dB, the speaker plays it. */
    private fun level(): Float {
        val over = if (onSpeaker()) (phoneDb - CEILING_DB).coerceAtLeast(0f) else 0f
        val gain = VOLUME * 10f.pow(-over / 20)
        media?.setVolume(gain, gain)
        return phoneDb - over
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

        /**
         * The loudest the speaker plays it, in dB of the phone's music volume. Louder, the microphone hears so much of
         * it, squashed by the speaker, that a late copy is left in the take, heard as a chorus (Serj: "loud playback
         * from speakers bleeding too much into new record"), and a quiet instrument is buried under it (Serj: "it gets
         * absolutely buried"). -20 dB from 4.58 was too quiet to play along to (Serj, 4.73: "bring it back up 3 db").
         * Headphones are not held back.
         */
        const val CEILING_DB = -17f

        /** Where the sound goes, once one is plugged in or connected, rather than to the speaker. */
        val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
