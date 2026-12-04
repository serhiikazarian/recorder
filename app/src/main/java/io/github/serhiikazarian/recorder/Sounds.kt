package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import kotlin.math.abs

/** How loud the interface sounds play, against the phone's system volume. */
private const val VOLUME = 0.3f

/** How far the finger moves along the seek bar for each scrub grain: a fiftieth of it, so a nudge stays quiet. */
private const val SCRUB_STEP = 0.02f

/** The least time between two scrub grains, about their length, so a fast drag does not pile them up. */
private const val SCRUB_GAP_MS = 35L

/** A pause this long in the drag starts counting the distance afresh. */
private const val SCRUB_RESTART_MS = 250L

/** How much a scrub grain's pitch rises per whole seek bar dragged across in a second: half an octave. */
private const val SCRUB_PITCH_RISE = 0.5f

/** The highest a scrub grain goes, an octave up; also the most SoundPool allows. */
private const val SCRUB_PITCH_MAX = 2f

/** How loud a scrub grain over silence is, against one over the loudest part. */
private const val SCRUB_QUIET_LEVEL = 0.35f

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

    /** A small bright bell, 0.6 s long (res/raw/ding.ogg, made from four bell-like tones fading out). */
    private val ding = pool.load(context, R.raw.ding, 1)

    /** A grain of tape noise, 40 ms long (res/raw/scrub.ogg, made from band-passed pink noise). */
    private val scrub = pool.load(context, R.raw.scrub, 1)
    private var scrubbedAt = 0L
    private var scrubbedTo = 0f
    private var scrubTouchedAt = 0L

    /** Played as deleted recordings leave the list. */
    fun whoosh() = play(whoosh)

    /** Played as a recording gets a bookmark. */
    fun ding() = play(ding)

    /** Played with each number of the 3, 2, 1 countdown; over well before recording starts. */
    fun click() = play(click)

    /**
     * A fake tape scrub while the seek bar is dragged to [fraction] of a recording: a grain of noise,
     * one every [SCRUB_STEP] of the bar, so their number follows the distance and their pace the
     * speed. Louder where the recording is ([loudness] 0 to 1), higher the faster the finger moves.
     * Cheap enough to keep the drag smooth, unlike moving the real player.
     */
    fun scrub(fraction: Float, loudness: Float) {
        val now = SystemClock.uptimeMillis()
        val resting = now - scrubTouchedAt > SCRUB_RESTART_MS
        scrubTouchedAt = now
        if (resting) {
            scrubbedAt = now
            scrubbedTo = fraction
            return
        }
        val moved = abs(fraction - scrubbedTo)
        val since = now - scrubbedAt
        if (moved < SCRUB_STEP || since < SCRUB_GAP_MS) return
        val barsPerSecond = moved * 1000f / since
        scrubbedAt = now
        scrubbedTo = fraction
        val level = SCRUB_QUIET_LEVEL + (1 - SCRUB_QUIET_LEVEL) * loudness.coerceIn(0f, 1f)
        play(scrub, VOLUME * level, (1 + barsPerSecond * SCRUB_PITCH_RISE).coerceAtMost(SCRUB_PITCH_MAX))
    }

    private fun play(sound: Int, volume: Float = VOLUME, rate: Float = 1f) {
        if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        if (Recorder.state.value is RecState.Active) return
        pool.play(sound, volume, volume, 1, 0, rate)
    }

    fun release() = pool.release()
}
