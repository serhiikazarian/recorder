package io.github.serhiikazarian.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val TAG = "SoundStart"

/** How much sound each look at the microphone takes, in samples at [YAMNET_RATE]: a quarter of a second. */
private const val HOP = YAMNET_RATE / 4

/** The listener's own buffer, in seconds: room enough to keep every sample while YAMNet starts. */
private const val BUFFER_S = 4

/**
 * Waits for a voice or music on the microphone ([StartRules]), beside the take already recording, and gives the
 * [SystemClock.elapsedRealtime] the take starts from. Listens on the take's own path ([music] as it was started), so
 * the phone never switches the take's sound for it. A listener the phone refuses starts it now, and without YAMNet
 * the level alone decides: a refused part never stops a take. A listener that fails later keeps the whole take, so
 * nothing heard is cut and the take's other watches (room, time limit) never end with it. The caller has checked the microphone permission.
 */
internal suspend fun awaitSound(context: Context, music: Boolean): Long = withContext(Dispatchers.IO) {
    val record = listener(context, music) ?: return@withContext SystemClock.elapsedRealtime()
    val from = SystemClock.elapsedRealtime()
    try {
        Yamnet.open(context).use { firstSound(record, from, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Listening failed: the whole take is kept", e)
        from
    } finally {
        record.release()
    }
}

/** [awaitSound] on [record], listening since [from]; with [yamnet] null, every loud stretch is the sound. */
private suspend fun firstSound(record: AudioRecord, from: Long, yamnet: Yamnet?): Long {
    // Counted in samples, not by the clock: one lost while YAMNet starts only moves the start earlier.
    var heard = 0L
    val rules = StartRules()
    val window = FloatArray(YAMNET_SLICE)
    val hop = FloatArray(HOP)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = record.read(hop, 0, HOP, AudioRecord.READ_BLOCKING)
        // A listener that fails keeps the whole take, as one that throws does.
        if (read <= 0) return from
        window.copyInto(window, 0, read)
        hop.copyInto(window, YAMNET_SLICE - read, 0, read)
        val judge = rules.hop(levelDb(hop, read), at = from + heard * 1000 / YAMNET_RATE)
        heard += read
        // Started by a loud stretch YAMNet hears as a voice or music, or by any without it.
        if (judge && yamnet?.hears(window) != false) return checkNotNull(rules.startAt)
    }
}

/** [Yamnet.hearsSound], or yes when it fails: then the level alone decides, as without it. */
private fun Yamnet.hears(window: FloatArray): Boolean = try {
    hearsSound(window)
} catch (e: Exception) {
    Log.w(TAG, "YAMNet failed: the level alone decides", e)
    true
}

/**
 * A mono listener at YAMNet's rate on the chosen microphone, already listening: on the first path the phone gives, in
 * the take's own order ([AudioInput.sources]); null when it refuses them all.
 */
private fun listener(context: Context, music: Boolean): AudioRecord? =
    AudioInput.sources(context, music).firstNotNullOfOrNull { listener(context, it) }

@SuppressLint("MissingPermission")
private fun listener(context: Context, source: Int): AudioRecord? = try {
    val record = AudioRecord.Builder()
        .setAudioSource(source)
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(YAMNET_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .build(),
        )
        .setBufferSizeInBytes(YAMNET_RATE * Float.SIZE_BYTES * BUFFER_S)
        .build()
    if (record.state != AudioRecord.STATE_INITIALIZED) {
        record.release()
        error("The phone refused a listener")
    }
    AudioInput.chosenDevice(context)?.let { record.setPreferredDevice(it) }
    record.startRecording()
    record
} catch (e: Exception) {
    Log.w(TAG, "Cannot listen for the take's sound from source $source", e)
    null
}
