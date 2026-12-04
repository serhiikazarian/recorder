package io.github.serhiikazarian.recorder

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** WAV takes: the header, reading it back from a take cut off by a kill, trims and the loudness picture. */
class WavTest {
    private fun samples(vararg values: Int): ByteArray =
        ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            values.forEach { putShort(it.toShort()) }
        }.array()

    @Test
    fun headerReadsBackWithItsLengths() {
        val sound = samples(1, 2, 3, 4)
        val file = wavHeader(48_000, 2, sound.size.toLong()) + sound
        assertEquals(WAV_HEADER_BYTES, file.size - sound.size)
        assertEquals(WavLayout(48_000, 2, 44, 8), parseWav(file, file.size.toLong()))
    }

    @Test
    fun aTakeCutOffByAKillRunsToTheEndOfItsFileInWholeFrames() {
        // Written with no length; the kill left half a stereo frame at the end.
        val head = wavHeader(48_000, 2, 0)
        val layout = parseWav(head, head.size + 4_000L + 2)!!
        assertEquals(4_000L, layout.dataBytes)
        assertEquals(1_000L, layout.frames)
    }

    @Test
    fun aLengthPastTheEndOfTheFileIsCutToTheFile() {
        val head = wavHeader(48_000, 1, 1_000_000)
        assertEquals(100L, parseWav(head, head.size + 100L)!!.dataBytes)
    }

    @Test
    fun aFiveHourStereoTakeStillFitsTheHeader() {
        val bytes = 5L * 3600 * 48_000 * 4
        val head = wavHeader(48_000, 2, bytes)
        assertEquals(bytes, parseWav(head, head.size + bytes)!!.dataBytes)
    }

    @Test
    fun chunksBeforeTheSoundAreSkipped() {
        val plain = wavHeader(44_100, 2, 8)
        val list = "LIST".toByteArray() + byteArrayOf(3, 0, 0, 0) + byteArrayOf(1, 2, 3, 0)
        val file = plain.copyOfRange(0, 36) + list + plain.copyOfRange(36, 44) + samples(1, 2, 3, 4)
        assertEquals(WavLayout(44_100, 2, 56, 8), parseWav(file, file.size.toLong()))
    }

    @Test
    fun otherFilesAreNotTakenForWav() {
        assertNull(parseWav(ByteArray(0), 0))
        assertNull(parseWav("....ftypM4A ".toByteArray() + ByteArray(40), 52))
        // 24-bit sound is a WAV this app cannot cut or picture.
        val deep = wavHeader(48_000, 2, 0).also { it[34] = 24 }
        assertNull(parseWav(deep, 100))
        // A header cut off before its sound.
        assertNull(parseWav(wavHeader(48_000, 2, 0).copyOf(30), 30))
    }

    @Test
    fun readsTheLayoutFromAFile() {
        val file = File.createTempFile("take", ".wav")
        try {
            file.writeBytes(wavHeader(48_000, 1, 0) + samples(5, 6, 7))
            val layout = RandomAccessFile(file, "r").channel.use(::readWavLayout)
            assertEquals(WavLayout(48_000, 1, 44, 6), layout)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aTrimCopiesWholeSamplesBetweenTheHandles() {
        // One second of stereo at 1 kHz: 1,000 frames of 4 bytes.
        val layout = WavLayout(1_000, 2, 44, 4_000)
        assertEquals(44L + 250 * 4 to 500L * 4, wavCut(layout, 250, 750))
        // A handle past the end stops at the end.
        assertEquals(44L + 900 * 4 to 100L * 4, wavCut(layout, 900, 5_000))
        assertThrows(IllegalStateException::class.java) { wavCut(layout, 500, 500) }
        assertThrows(IllegalStateException::class.java) { wavCut(layout, 1_000, 2_000) }
    }

    @Test
    fun peakIsTheLoudestSampleEitherWay() {
        assertEquals(0, peakOf(ByteArray(8), 8))
        assertEquals(300, peakOf(samples(10, -300, 200), 6))
        // Only the bytes read count.
        assertEquals(10, peakOf(samples(10, -300), 2))
        // The lowest sample has no positive twin: kept within range.
        assertEquals(32767, peakOf(samples(-32768), 2))
    }

    @Test
    fun loudnessPictureFindsWhereTheSoundIs() {
        // 1,000 mono frames, silent but for a loud stretch in the last tenth.
        val sound = samples(*IntArray(1_000) { if (it >= 900) 16_000 else 0 })
        val layout = WavLayout(1_000, 1, 0, sound.size.toLong())
        val peaks = wavPeaks(layout, 10) { at, into ->
            val n = minOf(into.size.toLong(), sound.size - at).toInt()
            sound.copyInto(into, 0, at.toInt(), at.toInt() + n)
            n
        }
        assertArrayEquals(FloatArray(9) + floatArrayOf(1f), peaks, 0f)
    }

    @Test
    fun anEmptyWavHasAFlatPicture() {
        val peaks = wavPeaks(WavLayout(48_000, 2, 44, 0), 5) { _, _ -> error("nothing to read") }
        assertArrayEquals(FloatArray(5), peaks, 0f)
    }
}
