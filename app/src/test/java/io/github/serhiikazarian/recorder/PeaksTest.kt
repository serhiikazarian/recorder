package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How much of a recording the trim waveform decodes. */
class PeaksTest {
    @Test
    fun shortRecordingsAreDecodedWhole() {
        // A minute at 48 kHz is about 2,800 frames: within a budget of 3,000, every one is read.
        assertEquals(1, frameStride(durationUs = 60_000_000, sampleRate = 48_000, budget = 3_000))
        assertEquals(1, frameStride(durationUs = 0, sampleRate = 48_000, budget = 2_000))
    }

    @Test
    fun longRecordingsAreSampledWithinTheBudget() {
        val hour = 3_600_000_000L
        val stride = frameStride(hour, sampleRate = 48_000, budget = 2_000)
        val frames = hour * 48_000 / 1_000_000 / 1024
        assertEquals(85, stride)
        assertTrue(frames / stride <= 2_000)
    }
}
