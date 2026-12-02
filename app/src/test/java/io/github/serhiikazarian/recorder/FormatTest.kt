package io.github.serhiikazarian.recorder

import java.util.Locale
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
        assertEquals("100:00:00", formatClock(360_000_000))
        assertEquals("1:02:42", formatClock(3_762_999))
    }

    @Test
    fun clockUsesLatinDigitsInEveryLanguage() {
        val saved = Locale.getDefault()
        try {
            for (tag in listOf("ar-EG", "fa-IR", "hi-IN-u-nu-deva", "uk-UA")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals(tag, "1:02:42", formatClock(3_762_000))
                assertEquals(tag, "07:05", formatClock(425_000))
            }
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun pillClockKeepsOneShape() {
        fun plain(ms: Long) = formatPillClock(ms).codePoints()
            .map { if (it in 0x1D7F6..0x1D7FF) '0'.code + (it - 0x1D7F6) else it }
            .toArray().let { String(it, 0, it.size) }
        assertEquals("00:00", plain(0))
        assertEquals("07:05", plain(425_000))
        assertEquals("59:59", plain(3_599_000))
        assertEquals("60:00", plain(3_600_000))
        assertEquals("99:59", plain(5_999_000))
        // Same number of characters, and no ordinary digits, whatever the time.
        for (ms in longArrayOf(0, 111_000, 3_600_000, 5_999_000)) {
            val text = formatPillClock(ms)
            assertEquals(5, text.codePointCount(0, text.length))
            assertEquals(false, text.any { it in '0'..'9' })
        }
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
