package io.github.serhiikazarian.recorder

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How the Trim window's waveforms are kept on disk. */
class WaveformsTest {
    @Test
    fun aKeptWaveformReadsBackWithinOneStep() {
        val peaks = FloatArray(Waveforms.SLICES) { it / (Waveforms.SLICES - 1f) }
        val back = decodePeaks(encodePeaks(peaks))!!
        assertArrayEquals(peaks, back, 0.5f / 255)
    }

    @Test
    fun outOfRangeLoudnessIsHeldToTheScale() {
        val peaks = FloatArray(Waveforms.SLICES) { if (it % 2 == 0) -1f else 2f }
        val back = decodePeaks(encodePeaks(peaks))!!
        assertEquals(0f, back[0], 0f)
        assertEquals(1f, back[1], 0f)
    }

    @Test
    fun aFileOfTheWrongSizeIsNotAWaveform() {
        assertNull(decodePeaks(ByteArray(0)))
        assertNull(decodePeaks(ByteArray(Waveforms.SLICES - 1)))
        assertNull(decodePeaks(ByteArray(Waveforms.SLICES + 1)))
    }

    @Test
    fun aTrimmedRecordingGetsANewKey() {
        assertEquals("42-60000", waveformKey(42, 60_000))
        assertNotEquals(waveformKey(42, 60_000), waveformKey(42, 30_000))
    }
}
