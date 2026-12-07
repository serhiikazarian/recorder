package io.github.serhiikazarian.recorder

import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A raw take read back, whole and cut off the ways a dying process leaves it. */
class AdtsTest {
    /** A frame as the phone writes it: AAC-LC, 48 kHz, stereo, no checksum, [sound] after the header. */
    private fun frame(sound: ByteArray, rateIndex: Int = 3, channels: Int = 2): ByteArray {
        val size = sound.size + 7
        val header = intArrayOf(
            0xFF,
            0xF1,
            (1 shl 6) or (rateIndex shl 2) or (channels shr 2),
            ((channels and 3) shl 6) or (size shr 11),
            (size shr 3) and 0xFF,
            ((size and 7) shl 5) or 0x1F,
            0xFC,
        )
        return ByteArray(7) { header[it].toByte() } + sound
    }

    private fun sound(length: Int, fill: Int) = ByteArray(length) { fill.toByte() }

    /** A raw take on disk holding [bytes], as the recorder leaves it. */
    private fun file(bytes: ByteArray): File = File.createTempFile("take", ".aac").apply {
        deleteOnExit()
        writeBytes(bytes)
    }

    /** The format and count [AdtsFrames] finds in [raw], and the sound of every frame. */
    private fun read(raw: ByteArray): Pair<Pair<AdtsFormat, Long>?, List<ByteArray>> {
        val sounds = mutableListOf<ByteArray>()
        val result = RandomAccessFile(file(raw), "r").channel.use { channel ->
            val frames = AdtsFrames(channel)
            frames.next { at, bytes ->
                val sound = ByteBuffer.allocate(bytes)
                channel.readFully(sound, at)
                sounds += sound.array()
            }
            frames.format?.let { it to frames.count }
        }
        return result to sounds
    }

    @Test
    fun aWholeTakeIsReadFrameByFrame() {
        val (result, frames) = read(frame(sound(300, 1)) + frame(sound(412, 2)) + frame(sound(5, 3)))
        assertEquals(AdtsFormat(profile = 1, rateIndex = 3, channels = 2) to 3L, result)
        assertEquals(listOf(300, 412, 5), frames.map { it.size })
        assertArrayEquals(sound(412, 2), frames[1])
    }

    @Test
    fun aTakeCutOffMidFrameKeepsEveryFrameBeforeIt() {
        val whole = frame(sound(300, 1)) + frame(sound(300, 2))
        val cutInSound = whole + frame(sound(300, 3)).copyOf(120)
        val cutInHeader = whole + frame(sound(300, 3)).copyOf(4)
        for (raw in listOf(cutInSound, cutInHeader)) {
            val (result, frames) = read(raw)
            assertEquals(2L, result?.second)
            assertArrayEquals(sound(300, 2), frames.last())
        }
    }

    @Test
    fun whatIsNotAFrameEndsTheTake() {
        // Storage that lost power can leave zeros where sound was still to be written.
        val (result, _) = read(frame(sound(300, 1)) + ByteArray(4096) + frame(sound(300, 2)))
        assertEquals(1L, result?.second)
        // A header for another kind of sound is not this take's.
        val (mixed, _) = read(frame(sound(300, 1)) + frame(sound(300, 2), rateIndex = 4))
        assertEquals(1L, mixed?.second)
    }

    @Test
    fun aTakeWithoutOneWholeFrameIsEmpty() {
        for (raw in listOf(ByteArray(0), ByteArray(64), frame(sound(300, 1)).copyOf(200))) {
            assertNull(read(raw).first)
        }
    }

    @Test
    fun aTakeStillRecordingIsReadAsItsFramesComeInWhole() {
        val whole = frame(sound(300, 1)) + frame(sound(200, 2)) + frame(sound(100, 3))
        val raw = file(ByteArray(0))
        RandomAccessFile(raw, "r").channel.use { channel ->
            val frames = AdtsFrames(channel)
            val found = mutableListOf<Int>()
            // The recorder's writes end anywhere: in a header, in the sound, between frames.
            for (end in listOf(4, 200, 307, 320, 520, whole.size)) {
                raw.writeBytes(whole.copyOf(end))
                frames.next { _, bytes -> found += bytes }
            }
            assertEquals(listOf(300, 200, 100), found)
            assertEquals(3L, frames.count)
            // What comes after a frame that is not one is never read: the take ended there.
            raw.appendBytes(ByteArray(64) + frame(sound(50, 4)))
            frames.next { _, bytes -> found += bytes }
            assertEquals(3L, frames.count)
        }
    }

    @Test
    fun aLookCanStopAfterTheFirstFrames() {
        RandomAccessFile(file(frame(sound(300, 1)) + frame(sound(300, 2))), "r").channel.use { channel ->
            val frames = AdtsFrames(channel)
            frames.next(max = 1)
            assertEquals(1L, frames.count)
        }
    }

    @Test(expected = EOFException::class)
    fun soundThatReadsShortIsNeverTakenForSound() {
        RandomAccessFile(file(frame(sound(300, 1))), "r").channel.use { it.readFully(ByteBuffer.allocate(400), 0) }
    }

    @Test
    fun theFormatSaysWhatAnM4aNeedsToKnow() {
        val format = AdtsFormat(profile = 1, rateIndex = 3, channels = 2)
        assertEquals(48_000, format.sampleRate)
        // AAC-LC, 48 kHz, stereo: the two bytes every such .m4a carries.
        assertArrayEquals(byteArrayOf(0x11, 0x90.toByte()), format.config())
        assertArrayEquals(byteArrayOf(0x12, 0x08), AdtsFormat(profile = 1, rateIndex = 4, channels = 1).config())
        assertEquals(0L, format.timeUs(0))
        assertEquals(8_000_000L, format.timeUs(375)) // 384 000 samples
        // Five hours in: still exact, no overflow.
        assertEquals(18_000_000_000L, format.timeUs(843_750))
    }

    @Test
    fun aHeaderWithAChecksumIsReadPastIt() {
        val plain = frame(sound(300, 7))
        // The same frame with the checksum flag cleared and two checksum bytes after the header.
        val size = 300 + 9
        val checked = plain.copyOf(7) + byteArrayOf(0, 0) + sound(300, 7)
        checked[1] = 0xF0.toByte()
        checked[3] = ((plain[3].toInt() and 0xFC) or (size shr 11)).toByte()
        checked[4] = ((size shr 3) and 0xFF).toByte()
        checked[5] = (((size and 7) shl 5) or 0x1F).toByte()
        val (result, frames) = read(checked)
        assertEquals(1L, result?.second)
        assertArrayEquals(sound(300, 7), frames.single())
    }
}
