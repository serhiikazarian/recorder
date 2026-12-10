package io.github.serhiikazarian.recorder

import android.content.Context
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Waveforms for the Trim window, kept so it rarely has to decode one: in memory while the app runs,
 * and on disk between runs, a 90-byte file per recording. [preload] fills them in quietly after the
 * list loads, so by the time Trim opens, the waveform is usually there already.
 *
 * A waveform belongs to a recording's id and length, so one that has been trimmed is never shown
 * with its old sound; [forget] drops it at once anyway.
 */
object Waveforms {
    /** Slices in a waveform: one for each bar the Trim window draws. */
    const val SLICES = 90

    private const val TAG = "Waveforms"

    /** Waveforms kept in memory. */
    private const val MEMORY_SIZE = 256

    /** The newest recordings preload brings into memory; older ones only onto disk, never pushing these out. */
    private const val PRELOAD_TO_MEMORY = 200
    private val memory = LruCache<String, FloatArray>(MEMORY_SIZE)

    /** Recordings that could not be decoded in this run, so the background never retries them. */
    private val failed = Collections.synchronizedSet(HashSet<String>())

    /** Waveforms [preload] has seen to in this run, by key: on disk, the newest in memory too. */
    private val ready = Collections.synchronizedSet(HashSet<String>())

    /**
     * Gentle on the phone: one recording at a time, on a thread that gives way to everything else. Also where
     * [SoundTags] listens, so the two never read at once.
     */
    internal val quiet = Executors.newSingleThreadExecutor { task ->
        Thread(task, "waveforms").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    /** The waveform if it is in memory. Instant, so the Trim window can show it in its first frame. */
    fun inMemory(recording: Recording): FloatArray? = memory[waveformKey(recording.id, recording.durationMs)]

    /**
     * The waveform from memory or disk, decoding it only when neither has it. Blocking: call off the
     * main thread. Throws if the recording cannot be decoded.
     */
    suspend fun load(context: Context, recording: Recording): FloatArray = load(context, recording, toMemory = true)

    /** With [toMemory] false, only makes sure it is on disk, leaving memory to newer recordings. */
    private suspend fun load(context: Context, recording: Recording, toMemory: Boolean): FloatArray {
        val key = waveformKey(recording.id, recording.durationMs)
        memory[key]?.let { return it }
        val file = File(dir(context), key)
        val kept = try {
            if (file.exists()) decodePeaks(file.readBytes()) else null
        } catch (e: IOException) {
            null
        }
        val peaks = kept ?: readPeaks(context, recording.uri, SLICES).also { save(file, it) }
        if (toMemory) memory.put(key, peaks)
        return peaks
    }

    /**
     * Brings the newest [PRELOAD_TO_MEMORY] recordings' waveforms into memory, newest first: from
     * disk when kept there, which is quick, otherwise by reading the recording. Older ones are only
     * read onto disk, so a long list never pushes the newest out of memory. Stops the moment a recording starts, so it
     * never competes with the microphone. [recordings] is asked again after each one, so recordings
     * that arrive meanwhile come first. Waveforms of recordings no longer listed are removed.
     *
     * Light however long the list: what a pass has seen to stays in [ready], so the next pass, after any change
     * to the list, only looks at what is new and opens no file for the rest.
     */
    suspend fun preload(context: Context, recordings: () -> List<Recording>) = withContext(quiet) {
        val first = recordings().mapTo(HashSet()) { waveformKey(it.id, it.durationMs) }
        dir(context).listFiles()?.forEach { if (it.name !in first) it.delete() }
        ready.retainAll(first)
        var listed = recordings()
        var at = 0
        while (Recorder.state.value !is RecState.Active) {
            // A changed list is gone through from its top again; what is ready is passed over at once.
            val now = recordings()
            if (now !== listed) {
                listed = now
                at = 0
            }
            val next = listed.getOrNull(at) ?: break
            val toMemory = at++ < PRELOAD_TO_MEMORY
            val key = waveformKey(next.id, next.durationMs)
            if (key in failed || (key in ready && (!toMemory || memory[key] != null))) continue
            try {
                load(context, next, toMemory)
                ready += key
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No waveform for ${next.uri}", e)
                failed += key
            }
        }
    }

    /** Drops what is kept for the recording [id], whose sound has changed. */
    fun forget(context: Context, id: Long) {
        val prefix = "$id-"
        memory.snapshot().keys.filter { it.startsWith(prefix) }.forEach { memory.remove(it) }
        failed.removeAll { it.startsWith(prefix) }
        ready.removeAll { it.startsWith(prefix) }
        dir(context).listFiles()?.forEach { if (it.name.startsWith(prefix)) it.delete() }
    }

    private fun save(file: File, peaks: FloatArray) {
        try {
            file.writeBytes(encodePeaks(peaks))
        } catch (e: IOException) {
            Log.w(TAG, "Could not keep a waveform", e) // it is read again next time
        }
    }

    /** In the cache: Android may clear it when short of space, and then they are simply read again. */
    private fun dir(context: Context) = File(context.cacheDir, "waveforms").apply { mkdirs() }
}

/** The file name a waveform is kept under: it changes with the recording's length. */
internal fun waveformKey(id: Long, durationMs: Long) = "$id-$durationMs"

/** One byte for each slice, 0..255; the picture is far too coarse to need more. */
internal fun encodePeaks(peaks: FloatArray): ByteArray =
    ByteArray(peaks.size) { (peaks[it].coerceIn(0f, 1f) * 255).roundToInt().toByte() }

/** The waveform in [bytes], or null if they are not one (cut short, or from another version). */
internal fun decodePeaks(bytes: ByteArray): FloatArray? =
    if (bytes.size != Waveforms.SLICES) null else FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f }
