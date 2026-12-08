package io.github.serhiikazarian.recorder

import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/*
 * The raw sound of a take, as it is written while recording: AAC frames one after another, each behind a short
 * header that says how long it is (ADTS). Unlike an .m4a, which plays only once its index is written at the end,
 * such a file is whole up to its last complete frame at every moment, so a take cut off by the process dying
 * loses nothing but that last frame. Kept apart from Android so tests can feed it damaged files.
 */

/** A frame's header without a checksum; with one, two more bytes follow. */
internal const val ADTS_HEADER_BYTES = 7

/** The checksum some encoders add after the header; skipped. */
private const val CHECKSUM_BYTES = 2

/** The longest a frame can say it is, header included: 13 bits. */
const val ADTS_MAX_FRAME = 8191

/** Samples in every AAC frame, for each channel. */
const val SAMPLES_PER_AAC_FRAME = 1024

/** The sampling rates a header can name, by its index. */
private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

/** What a raw take's frames are: read from its first header, the same in every frame after. */
data class AdtsFormat(
    /** The kind of AAC, as its header numbers it (1 is the usual AAC-LC). */
    val profile: Int,
    val rateIndex: Int,
    val channels: Int,
) {
    val sampleRate: Int get() = RATES[rateIndex]

    /** The two bytes an .m4a keeps to tell a decoder what its sound is (the AudioSpecificConfig). */
    fun config(): ByteArray {
        val kind = profile + 1
        return byteArrayOf(
            ((kind shl 3) or (rateIndex shr 1)).toByte(),
            (((rateIndex and 1) shl 7) or (channels shl 3)).toByte(),
        )
    }

    /** How many frames make a second. */
    fun perSecond(): Double = sampleRate.toDouble() / SAMPLES_PER_AAC_FRAME

    /** When frame number [frame] starts, in microseconds from the start of the take. */
    fun timeUs(frame: Long): Long = frame * SAMPLES_PER_AAC_FRAME * 1_000_000 / sampleRate
}

/** One header: the frame's [format], how many bytes of sound follow it, and how many bytes come between. */
internal class AdtsHeader(val format: AdtsFormat, val soundBytes: Int, val checksumBytes: Int)

/** Reads the [ADTS_HEADER_BYTES] in [bytes] as a header; null when they are not one. */
internal fun adtsHeader(bytes: ByteArray): AdtsHeader? {
    val b = IntArray(ADTS_HEADER_BYTES) { bytes[it].toInt() and 0xFF }
    // Twelve set bits mark a frame's start; the layer bits after them are always zero.
    if (b[0] != 0xFF || b[1] and 0xF6 != 0xF0) return null
    val checksum = if (b[1] and 1 == 0) CHECKSUM_BYTES else 0
    val rateIndex = (b[2] shr 2) and 0x0F
    val channels = ((b[2] and 1) shl 2) or (b[3] shr 6)
    val frameBytes = ((b[3] and 3) shl 11) or (b[4] shl 3) or (b[5] shr 5)
    val soundBytes = frameBytes - ADTS_HEADER_BYTES - checksum
    if (rateIndex >= RATES.size || channels == 0 || soundBytes <= 0) return null
    return AdtsHeader(AdtsFormat(profile = b[2] shr 6, rateIndex, channels), soundBytes, checksum)
}

/**
 * Reads a raw take frame by frame, also one still being written: each [next] finds the frames that have come in whole
 * since the last. Stops for good at the first frame that is not one, or not of the same [AdtsFormat] as the first:
 * everything before it is good. A frame cut off at the end is waited for. The one reader of raw takes, for the file
 * written ahead while recording ([SaveAhead]) and the one written whole ([Takes]).
 */
internal class AdtsFrames(private val channel: FileChannel) {
    /** The take's format, from its first whole frame; null until there is one. */
    var format: AdtsFormat? = null
        private set

    /** Whole frames found so far. */
    var count = 0L
        private set

    private var at = 0L
    private var ended = false
    private val head = ByteBuffer.allocate(ADTS_HEADER_BYTES)

    /**
     * Hands [onFrame] where each whole frame found since the last look has its sound, and how many bytes; up to [max]
     * frames in all. Throws when the file reads shorter than its size said.
     */
    fun next(max: Long = Long.MAX_VALUE, onFrame: (soundAt: Long, bytes: Int) -> Unit = { _, _ -> }) {
        while (!ended && count < max) {
            val size = channel.size()
            if (at + ADTS_HEADER_BYTES > size) return
            head.clear()
            channel.readFully(head, at)
            val header = adtsHeader(head.array())
            if (header == null || (format != null && header.format != format)) {
                ended = true
                return
            }
            val soundAt = at + ADTS_HEADER_BYTES + header.checksumBytes
            if (soundAt + header.soundBytes > size) return
            format = header.format
            at = soundAt + header.soundBytes
            count++
            onFrame(soundAt, header.soundBytes)
        }
    }
}

/** Fills [buffer] from [position] in the file on; throws [EOFException] when the file ends first. */
internal fun FileChannel.readFully(buffer: ByteBuffer, position: Long) {
    var at = position
    while (buffer.hasRemaining()) {
        val read = read(buffer, at)
        if (read < 0) throw EOFException("The sound ended early at $at")
        at += read
    }
}
