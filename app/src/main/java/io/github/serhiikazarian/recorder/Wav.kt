package io.github.serhiikazarian.recorder

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max

/*
 * WAV files, kept apart from Android so tests can run them. A WAV is a short header and then plain 16-bit samples, so
 * a take cut off by a kill holds every sample written up to then; only the header's two lengths are wrong, and they are
 * set when the recording's file is written from the take ([WavTake], Recordings).
 */

/** Bytes in the header [wavHeader] writes. */
internal const val WAV_HEADER_BYTES = 44

/** How much of a file's start is read to find its sound: room for the chunks some apps put before it. */
private const val WAV_HEAD_READ = 64 * 1024

/** The format tags of plain samples: PCM, and the "extensible" form that apps use for more than two channels. */
private const val FORMAT_PCM = 1
private const val FORMAT_EXTENSIBLE = 0xFFFE

/** A data length of zero or all ones: not known, the sound runs to the end of the file (a take cut off). */
private const val UNKNOWN_LENGTH = 0xFFFFFFFFL

/** How many stretches of sound are read for each slice of a loudness picture ([wavPeaks]). */
private const val WINDOWS_PER_SLICE = 8

/** At most this many sample frames in each stretch: about 20 ms. */
private const val WINDOW_FRAMES = 1024

/** Where the sound of a 16-bit WAV file lies, and what it is. */
internal data class WavLayout(val sampleRate: Int, val channels: Int, val dataStart: Long, val dataBytes: Long) {
    /** Bytes in one sample for every channel. */
    val frameBytes: Int get() = channels * 2
    val frames: Long get() = dataBytes / frameBytes
    val durationMs: Long get() = frames * 1000 / sampleRate

    /** The sound a take's recording keeps: once [TakeEnd.STOPPED], without the Stop tap's end ([keptOnStop]). */
    fun kept(end: TakeEnd) =
        if (end == TakeEnd.STOPPED) copy(dataBytes = keptOnStop(frames, sampleRate.toDouble()) * frameBytes) else this
}

/** A 16-bit sample's full scale: a sample over it is -1..1. */
internal const val FULL_SCALE = 32768f

/** The sound in the WAV [channel] that a take's recording keeps ([WavLayout.kept]); throws, naming [what], if none. */
internal fun readKeptLayout(channel: FileChannel, end: TakeEnd, what: Any): WavLayout {
    val layout = checkNotNull(readWavLayout(channel)) { "No sound in $what" }.kept(end)
    check(layout.frames > 0) { "No sound in $what" }
    return layout
}

/** The header of a 16-bit WAV holding [dataBytes] of sound. */
internal fun wavHeader(sampleRate: Int, channels: Int, dataBytes: Long): ByteArray {
    val data = dataBytes.coerceIn(0, UNKNOWN_LENGTH - (WAV_HEADER_BYTES - 8))
    return ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt((data + WAV_HEADER_BYTES - 8).toInt())
        put("WAVEfmt ".toByteArray())
        putInt(16)
        putShort(FORMAT_PCM.toShort())
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * channels * 2)
        putShort((channels * 2).toShort())
        putShort(16)
        put("data".toByteArray())
        putInt(data.toInt())
    }.array()
}

/**
 * Finds the sound in a WAV file whose start is [head] and whose length is [fileBytes]. Null when it is not a 16-bit PCM
 * WAV. The sound is never taken to run past the end of the file, and is cut to whole frames.
 */
internal fun parseWav(head: ByteArray, fileBytes: Long): WavLayout? {
    val bytes = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
    if (head.size < 12 || head.tag(0) != "RIFF" || head.tag(8) != "WAVE") return null
    var next = 12L
    var rate = 0
    var channels = 0
    while (next + 8 <= head.size) {
        val at = next.toInt()
        val size = bytes.getInt(at + 4).toLong() and UNKNOWN_LENGTH
        when (head.tag(at)) {
            "fmt " -> {
                if (at + 24 > head.size) return null
                val tag = bytes.getShort(at + 8).toInt() and 0xFFFF
                val bits = bytes.getShort(at + 22).toInt()
                if ((tag != FORMAT_PCM && tag != FORMAT_EXTENSIBLE) || bits != 16) return null
                channels = bytes.getShort(at + 10).toInt()
                rate = bytes.getInt(at + 12)
            }
            "data" -> {
                if (rate <= 0 || channels <= 0) return null
                val start = at + 8L
                val room = (fileBytes - start).coerceAtLeast(0)
                val told = if (size == 0L || size == UNKNOWN_LENGTH) room else minOf(size, room)
                return WavLayout(rate, channels, start, told / (channels * 2) * (channels * 2))
            }
        }
        // Chunks are padded to an even length.
        next += 8 + ((size + 1) and 1L.inv())
    }
    return null
}

private fun ByteArray.tag(at: Int) = String(this, at, 4, Charsets.US_ASCII)

/** The layout of the WAV open in [channel]; null when it is not a 16-bit PCM WAV. */
internal fun readWavLayout(channel: FileChannel): WavLayout? {
    val size = channel.size()
    val head = ByteBuffer.allocate(minOf(size, WAV_HEAD_READ.toLong()).toInt())
    while (head.hasRemaining() && channel.read(head, head.position().toLong()) > 0) Unit
    return parseWav(head.array().copyOf(head.position()), size)
}

/**
 * The part of a WAV that a trim keeping [startMs]..[endMs] copies: where it starts in the file, and how many bytes.
 * Sample-exact, so nothing fades in. Throws when nothing is left between the two.
 */
internal fun wavCut(layout: WavLayout, startMs: Long, endMs: Long): Pair<Long, Long> {
    val first = (startMs * layout.sampleRate / 1000).coerceIn(0, layout.frames)
    val last = (endMs * layout.sampleRate / 1000).coerceIn(first, layout.frames)
    check(last > first) { "Nothing left between the handles" }
    return layout.dataStart + first * layout.frameBytes to (last - first) * layout.frameBytes
}

/** The loudest of the first [count] bytes of 16-bit little-endian samples in [bytes], 0 to 32767. */
internal fun peakOf(bytes: ByteArray, count: Int): Int {
    var peak = 0
    var i = 0
    while (i + 1 < count) {
        val sample = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort().toInt()
        peak = max(peak, abs(sample))
        i += 2
    }
    return peak.coerceAtMost(Short.MAX_VALUE.toInt())
}

/**
 * A WAV's loudness picture, as [readPeaks] gives for other files: [count] slices, each its loudest sample, scaled so
 * the loudest slice is 1. A few short stretches are read from each slice, never the whole file, so three hours take
 * as long as a minute. [read] fills a buffer from a place in the file and says how many bytes it got.
 */
internal fun wavPeaks(layout: WavLayout, count: Int, read: (at: Long, into: ByteArray) -> Int): FloatArray {
    val peaks = FloatArray(count)
    val windows = count * WINDOWS_PER_SLICE
    if (layout.frames == 0L || count == 0) return peaks
    val windowFrames = (layout.frames / windows).coerceIn(1, WINDOW_FRAMES.toLong())
    val buffer = ByteArray((windowFrames * layout.frameBytes).toInt())
    for (w in 0 until windows) {
        val frame = w * layout.frames / windows
        val got = read(layout.dataStart + frame * layout.frameBytes, buffer)
        if (got <= 0) continue
        val slice = w / WINDOWS_PER_SLICE
        peaks[slice] = max(peaks[slice], peakOf(buffer, got) / FULL_SCALE)
    }
    val loudest = peaks.max()
    if (loudest > 0f) for (i in peaks.indices) peaks[i] /= loudest
    return peaks
}
