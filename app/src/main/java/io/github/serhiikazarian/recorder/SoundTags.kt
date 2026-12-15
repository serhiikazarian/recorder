package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** How many stretches of about a second, spread over a recording, YAMNet listens to: some 10 s however long it is. */
private const val LISTEN_RUNS = 10

/** Frames decoded in a row for one stretch: a second of AAC at 48 kHz, and a first, left out as the decoder warms. */
private const val RUN_FRAMES = 48

/** A jump in the decoded sound's time of more than this (µs) begins the next stretch. */
private const val RUN_GAP_US = 10_000L

/**
 * What each recording sounds like ([SoundTag]), for its card: heard by YAMNet ([Yamnet]) quietly in the background,
 * newest recordings first, and kept in a small file so each is heard once. A tag belongs to a recording's id and
 * length, like its waveform ([waveformKey]), so a trimmed one is heard again. The file keeps the [Family] heard, so
 * families can be regrouped into other tags without hearing anything again.
 */
object SoundTags {
    private const val TAG = "SoundTags"
    private const val FILE = "sound-tags"

    private val kept = MutableStateFlow<Map<String, String>?>(null)
    private val tags = MutableStateFlow<Map<String, SoundTag>>(emptyMap())

    /** Recordings that could not be read in this run, so the background never retries them. */
    private val failed = Collections.synchronizedSet(HashSet<String>())

    /** Each heard recording's tag, by [waveformKey]. */
    val heard: StateFlow<Map<String, SoundTag>> = tags

    /** Reads the kept tags, once a run: the first of the screen and [listen] to ask. Blocking. */
    @Synchronized
    fun load(context: Context) {
        if (kept.value != null) return
        val lines = try {
            file(context).takeIf { it.exists() }?.readLines().orEmpty()
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the tags", e)
            emptyList()
        }
        val families = Family.entries.mapTo(HashSet()) { it.name } // an older run's "-" (nothing clear) is heard again
        val pairs = lines.map { it.split(' ') }.filter { it.size == 2 && it[1] in families }
        keep(context, pairs.associate { it[0] to it[1] })
    }

    /**
     * Listens to each listed recording not yet heard, newest first, and keeps its tag. [recordings] is asked again
     * after each one, so recordings that arrive meanwhile come first. Stops the moment a recording starts, so it never
     * competes with the microphone. Tags of recordings no longer listed are dropped. Overdubs are skipped: their
     * category is their own (odb).
     */
    suspend fun listen(context: Context, recordings: () -> List<Recording>) = withContext(Waveforms.quiet) {
        load(context)
        val first = recordings().filterNot { it.overdub }.mapTo(HashSet()) { waveformKey(it.id, it.durationMs) }
        val all = kept.value.orEmpty()
        if (first.isNotEmpty() && !first.containsAll(all.keys)) keep(context, all.filterKeys { it in first })
        var yamnet: Yamnet? = null
        try {
            var listed = recordings()
            var at = 0
            while (Recorder.state.value !is RecState.Active) {
                yield() // the waveforms' pass, on the same thread, goes first
                val now = recordings()
                if (now !== listed) {
                    listed = now
                    at = 0
                }
                val next = listed.getOrNull(at++) ?: break
                val key = waveformKey(next.id, next.durationMs)
                if (next.overdub || key in kept.value.orEmpty() || key in failed) continue
                val ear = yamnet ?: Yamnet.open(context)?.also { yamnet = it } ?: break
                try {
                    val family = ear.hear(sound(context, next.uri), YAMNET_RATE).family()
                    if (family == null) failed += key else keep(context, kept.value.orEmpty() + (key to family.name))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not hear ${next.uri}", e)
                    failed += key
                }
            }
        } finally {
            yamnet?.close()
        }
    }

    private fun keep(context: Context, now: Map<String, String>) {
        val before = kept.value
        kept.value = now
        tags.value = now.mapNotNull { (key, family) -> Family.valueOf(family).tag?.let { key to it } }.toMap()
        if (before == null) return
        try {
            file(context).writeText(now.entries.joinToString("") { "${it.key} ${it.value}\n" })
        } catch (e: IOException) {
            Log.w(TAG, "Could not keep the tags", e) // heard again next time
        }
    }

    /** Stretches of [uri]'s sound, mono at [YAMNET_RATE], spread over it ([LISTEN_RUNS]). Blocking. */
    private fun sound(context: Context, uri: Uri): List<FloatArray> =
        Recordings.withWav(context, uri) { file, layout -> wavRuns(file, layout) } ?: decodedRuns(context, uri)

    /** [sound] for a WAV, read straight: the whole of a short one, otherwise a second at a time. */
    private fun wavRuns(file: FileChannel, layout: WavLayout): List<FloatArray> {
        val second = layout.sampleRate.toLong()
        val whole = layout.frames <= second * LISTEN_RUNS
        val starts = if (whole) listOf(0L) else List(LISTEN_RUNS) { it * (layout.frames - second) / (LISTEN_RUNS - 1) }
        val frames = if (whole) layout.frames else second
        return starts.map { wavSound(file, layout, it, frames) }
    }

    /** [sound] for a compressed recording: [LISTEN_RUNS] runs of [RUN_FRAMES] frames decoded, the rest passed over. */
    private fun decodedRuns(context: Context, uri: Uri): List<FloatArray> {
        val runs = ArrayList<ArrayList<FloatArray>>()
        var rate = YAMNET_RATE
        var endUs = 0L
        val stride = { format: MediaFormat ->
            val durationUs = format.getLong(MediaFormat.KEY_DURATION)
            frameStride(durationUs, format.getInteger(MediaFormat.KEY_SAMPLE_RATE), LISTEN_RUNS * RUN_FRAMES)
        }
        decodeAudio(context, uri, stride, run = RUN_FRAMES) { timeUs, samples, format ->
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val sound = mono(samples, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            // A run's first piece is decoded without the one before it, so it is left out.
            if (runs.isEmpty() || timeUs - endUs > RUN_GAP_US) runs.add(ArrayList()) else runs.last().add(sound)
            endUs = timeUs + sound.size * 1_000_000L / rate
            true
        }
        return runs.map { atYamnetRate(joined(it), rate) }
    }

    /** In the app's own files: hearing them all again would take minutes. */
    private fun file(context: Context) = File(context.filesDir, FILE)
}

/** [frames] of the WAV open in [file], from frame [from], mono at [YAMNET_RATE]. Blocking. */
internal fun wavSound(file: FileChannel, layout: WavLayout, from: Long, frames: Long): FloatArray {
    val bytes = ByteBuffer.allocate((frames * layout.frameBytes).toInt()).order(ByteOrder.LITTLE_ENDIAN)
    file.readFully(bytes, layout.dataStart + from * layout.frameBytes)
    bytes.flip()
    return atYamnetRate(mono(bytes.asShortBuffer(), layout.channels), layout.sampleRate)
}

/** [samples], 16-bit with [channels] side by side, as one channel from -1 to 1. */
internal fun mono(samples: ShortBuffer, channels: Int): FloatArray {
    val at = samples.position()
    return FloatArray(samples.remaining() / channels) { f ->
        var sum = 0
        for (c in 0 until channels) sum += samples.get(at + f * channels + c)
        sum / (FULL_SCALE * channels)
    }
}

/** [pieces] one after another, in one array. */
internal fun joined(pieces: List<FloatArray>): FloatArray {
    val all = FloatArray(pieces.sumOf { it.size })
    var at = 0
    for (piece in pieces) {
        piece.copyInto(all, at)
        at += piece.size
    }
    return all
}
