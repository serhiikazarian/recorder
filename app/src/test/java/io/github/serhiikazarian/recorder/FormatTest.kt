package io.github.serhiikazarian.recorder

import java.time.ZoneId
import java.time.ZonedDateTime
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
        // The big timer shows whole seconds only (1.41): no tenths after them.
        assertEquals("00:42", formatClock(42_999))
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
    fun daysSplitAtLocalMidnight() {
        val kyiv = ZoneId.of("Europe/Kyiv")
        fun at(day: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, kyiv).toInstant().toEpochMilli()
        assertEquals(epochDay(at(2, 0, 1), kyiv), epochDay(at(2, 23, 59), kyiv))
        assertEquals(epochDay(at(2, 0, 1), kyiv) - 1, epochDay(at(1, 23, 59), kyiv))
        // 01:00 in Kyiv is still the previous day in UTC: the phone's zone decides.
        assertEquals(epochDay(at(2, 1, 0), kyiv) - 1, epochDay(at(2, 1, 0), ZoneId.of("UTC")))
    }

    @Test
    fun levels() {
        assertEquals(0f, levelFromAmplitude(0), 0f)
        assertEquals(1f, levelFromAmplitude(32767), 0.001f)
        assertEquals(0f, levelFromAmplitude(1), 0f) // far below the -48 dB floor
        // -24 dB sits halfway up the scale
        assertEquals(0.5f, levelFromAmplitude(2067), 0.01f)
        // Music mode's deeper scale: -24 dB stands two thirds up, -36 dB halfway, the top stays the top
        assertEquals(0.667f, levelFromAmplitude(2067, MUSIC_FLOOR_DB), 0.01f)
        assertEquals(0.5f, levelFromAmplitude(518, MUSIC_FLOOR_DB), 0.01f)
        assertEquals(1f, levelFromAmplitude(32767, MUSIC_FLOOR_DB), 0.001f)
    }

    @Test
    fun sanitizeNames() {
        assertEquals("Interview 2", Recordings.sanitize("  Interview / 2  "))
        assertEquals("a b", Recordings.sanitize("a:\t*b"))
        assertEquals("", Recordings.sanitize(" .. "))
        assertEquals("Інтерв’ю", Recordings.sanitize("Інтерв’ю"))
    }

    @Test
    fun speedButtonStepsUpThenWrapsToNormal() {
        var speed = 1f
        val seen = List(5) { speed.also { speed = nextSpeed(it) } }
        assertEquals(listOf(1f, 1.3f, 1.5f, 2f, 1f), seen)
        assertEquals(1f, nextSpeed(3f), 0f)
    }

    @Test
    fun speedReadsWithoutTrailingZeros() {
        assertEquals("1×", formatSpeed(1f))
        assertEquals("1.3×", formatSpeed(1.3f))
        assertEquals("1.5×", formatSpeed(1.5f))
        assertEquals("2×", formatSpeed(2f))
    }
}
