package io.github.serhiikazarian.recorder

import java.io.EOFException
import java.io.InputStream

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
 * Reads a raw take frame by frame: each whole frame's sound is put at the start of [buffer] (at least
 * [ADTS_MAX_FRAME] long) and handed to [onFrame] with its length. Stops, without complaint, at the end or at
 * the first frame that is cut off, is not a frame, or is not of the same [AdtsFormat] as the first: everything
 * before it is good. Returns the format and how many frames were handed over; null when there was not one.
 */
internal fun readAdts(
    input: InputStream,
    buffer: ByteArray,
    onFrame: (format: AdtsFormat, bytes: Int) -> Unit,
): Pair<AdtsFormat, Long>? {
    val head = ByteArray(ADTS_HEADER_BYTES)
    var format: AdtsFormat? = null
    var frames = 0L
    try {
        while (true) {
            input.readFully(head, ADTS_HEADER_BYTES)
            val header = adtsHeader(head) ?: break
            if (format != null && header.format != format) break
            input.readFully(buffer, header.checksumBytes)
            input.readFully(buffer, header.soundBytes)
            format = header.format
            onFrame(header.format, header.soundBytes)
            frames++
        }
    } catch (e: EOFException) {
        // The end, or a last frame cut off partway: what came before it stands.
    }
    return format?.let { it to frames }
}

/** Whether a raw take holds at least one whole frame of sound. */
internal fun hasAdtsFrame(input: InputStream): Boolean {
    val head = ByteArray(ADTS_HEADER_BYTES)
    return try {
        input.readFully(head, ADTS_HEADER_BYTES)
        val header = adtsHeader(head) ?: return false
        input.readFully(ByteArray(ADTS_MAX_FRAME), header.checksumBytes + header.soundBytes)
        true
    } catch (e: EOFException) {
        false
    }
}

/** Fills the first [count] bytes of [into], or throws [EOFException] when the stream ends before that. */
private fun InputStream.readFully(into: ByteArray, count: Int) {
    var done = 0
    while (done < count) {
        val read = read(into, done, count - done)
        if (read < 0) throw EOFException()
        done += read
    }
}
