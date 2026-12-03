package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool

/** How loud the interface sounds play, against the phone's system volume. */
private const val VOLUME = 0.3f

/**
 * The app's few interface sounds: short, quiet, and kept in memory so they play at once.
 * They follow the phone's system volume and stay silent in silent or vibrate mode, and while
 * recording, so they never end up on a recording.
 */
class Sounds(context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val pool = SoundPool.Builder()
        .setMaxStreams(1)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    /** A soft rush of air, a third of a second long (res/raw/whoosh.ogg, made from filtered noise). */
    private val whoosh = pool.load(context, R.raw.whoosh, 1)

    /** A dry wooden tick, 70 ms long (res/raw/click.ogg, made from a few fast-fading tones). */
    private val click = pool.load(context, R.raw.click, 1)

    /** Played as deleted recordings leave the list. */
    fun whoosh() = play(whoosh)

    /** Played with each number of the 3, 2, 1 countdown; over well before recording starts. */
    fun click() = play(click)

    private fun play(sound: Int) {
        if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        if (Recorder.state.value is RecState.Active) return
        pool.play(sound, VOLUME, VOLUME, 1, 0, 1f)
    }

    fun release() = pool.release()
}
