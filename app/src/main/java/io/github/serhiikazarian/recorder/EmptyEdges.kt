package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaFormat
import android.net.Uri

/** How long a recording's empty start ([leadMs]) and end ([tailMs]) are, in ms; 0 for an end that is not empty. */
internal class EmptyEdges(val leadMs: Long, val tailMs: Long) {
    companion object {
        /**
         * The empty ends ([emptyEdgeMs]) worth marking ([worthMarking]) of the recording at [uri], [durationMs] long, as YAMNet hears them, or by
         * level alone without it; null when neither end is empty. Blocking: never on the main thread. Throws when the
         * file cannot be read.
         */
        fun find(context: Context, uri: Uri, durationMs: Long): EmptyEdges? {
            val scanMs = minOf(EDGE_SCAN_MS, durationMs)
            val head = edgeSound(context, uri, 0, scanMs)
            val tail = if (scanMs == durationMs) head else edgeSound(context, uri, durationMs - scanMs, scanMs)
            val edges = Yamnet.open(context).use { yamnet ->
                fun edge(sound: FloatArray, fromEnd: Boolean) = emptyEdgeMs(
                    levels(sound, fromEnd = fromEnd),
                    yamnet?.let { sounding(it, sound, fromEnd = fromEnd) },
                ).takeIf { worthMarking(it, durationMs) } ?: 0L

                EmptyEdges(leadMs = edge(head, fromEnd = false), tailMs = edge(tail, fromEnd = true))
            }
            return edges.takeIf { (it.leadMs > 0 || it.tailMs > 0) && it.leadMs + it.tailMs < durationMs }
        }
    }
}

/** Each [EDGE_BLOCK_MS] block's level of [sound], at [YAMNET_RATE], in dB, from its start or [fromEnd] its end. */
private fun levels(sound: FloatArray, fromEnd: Boolean): DoubleArray {
    val block = YAMNET_RATE * EDGE_BLOCK_MS / 1000
    val count = sound.size / block
    return DoubleArray(count) {
        val from = if (fromEnd) sound.size - (it + 1) * block else it * block
        levelDb(sound.copyOfRange(from, from + block), block)
    }
}

/**
 * Whether YAMNet hears a voice or music in [sound] over its bar, as the countdown's start on sound does, so the record
 * tap's knock is not taken for a drum: in the slice that begins [EDGE_HOP_MS] times the index in from its start, or
 * [fromEnd] that ends that far in from its end.
 */
private fun sounding(yamnet: Yamnet, sound: FloatArray, fromEnd: Boolean): (Int) -> Boolean = { i ->
    val hop = YAMNET_RATE * EDGE_HOP_MS / 1000
    val from = if (fromEnd) sound.size - i * hop - YAMNET_SLICE else i * hop
    val slice = FloatArray(YAMNET_SLICE) { sound.getOrElse(from + it) { 0f } }
    yamnet.hearsSound(slice)
}

/** [lengthMs] of the sound of [uri] from [fromMs] on, mono at [YAMNET_RATE]. Blocking. */
private fun edgeSound(context: Context, uri: Uri, fromMs: Long, lengthMs: Long): FloatArray =
    Recordings.withWav(context, uri) { file, layout ->
        val from = (fromMs * layout.sampleRate / 1000).coerceAtMost(layout.frames)
        wavSound(file, layout, from, minOf(lengthMs * layout.sampleRate / 1000, layout.frames - from))
    } ?: decodedSound(context, uri, fromMs * 1000, (fromMs + lengthMs) * 1000)

/** [edgeSound] for a compressed recording: every frame from [fromUs] until [endUs] decoded. */
private fun decodedSound(context: Context, uri: Uri, fromUs: Long, endUs: Long): FloatArray {
    val pieces = ArrayList<FloatArray>()
    var rate = YAMNET_RATE
    decodeAudio(context, uri, stride = { 1 }, fromUs = fromUs) { timeUs, samples, format ->
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (timeUs >= fromUs) pieces += mono(samples, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        timeUs < endUs
    }
    return atYamnetRate(joined(pieces), rate)
}
