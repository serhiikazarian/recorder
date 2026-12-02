package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun clock() {
        assertEquals("00:00", formatClock(0))
        assertEquals("00:00", formatClock(-5))
        assertEquals("00:59", formatClock(59_999))
        assertEquals("01:00", formatClock(60_000))
        assertEquals("59:59", formatClock(3_599_000))
        assertEquals("1:00:00", formatClock(3_600_000))
        assertEquals("10:00:07", formatClock(36_007_000))
    }

    @Test
    fun tenthsDigit() {
        assertEquals(0, tenths(0))
        assertEquals(3, tenths(42_300))
        assertEquals(9, tenths(999))
    }

    @Test
    fun levels() {
        assertEquals(0f, levelFromAmplitude(0), 0f)
        assertEquals(1f, levelFromAmplitude(32767), 0.001f)
        assertEquals(0f, levelFromAmplitude(1), 0f) // far below the -48 dB floor
        // -24 dB sits halfway up the scale
        assertEquals(0.5f, levelFromAmplitude(2067), 0.01f)
    }

    @Test
    fun sanitizeNames() {
        assertEquals("Interview 2", Recordings.sanitize("  Interview / 2  "))
        assertEquals("a b", Recordings.sanitize("a:\t*b"))
        assertEquals("", Recordings.sanitize(" .. "))
        assertEquals("Інтерв’ю", Recordings.sanitize("Інтерв’ю"))
    }
}
