package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A new card's length never jumps between saving and saved (Serj, 5.34: an overdub "jumped 1 sec diff again"): its
 * .m4a plays an encoder's padding longer than its sound, which ticked the seconds over whenever the sound ended in a
 * second's last few ms.
 */
class CardLengthTest {
    /** How long an AAC frame of 1024 samples plays at [rate], in ms, rounded up. */
    private fun aacFrameMs(rate: Int) = (1024 * 1000 + rate - 1) / rate.toLong()

    @Test
    fun `an overdub's card reads the same from Stop to saved, whatever the encoder pads`() {
        for (rate in listOf(44_100, 48_000)) {
            for (channels in 1..2) {
                // Every length across a few second boundaries, a frame of sound at a time.
                for (frames in rate * 3L..rate * 5L step 7) {
                    // What the card lists from Stop: the voice as Stop keeps it, as Takes.rawLengthMs reads it.
                    val saving = WavLayout(rate, channels, 44, frames * channels * 2).kept(TakeEnd.STOPPED).durationMs
                    // Its file: the same sound, plus up to four AAC frames of the encoder's priming and padding.
                    for (padFrames in 0..4) {
                        val file = saving + padFrames * aacFrameMs(rate)
                        val saved = shownLength(saving, file)
                        assertEquals("$rate Hz, $frames frames, +$padFrames", formatClock(saving), formatClock(saved))
                        // Playing it, the times under the bar end where the card says, never past it.
                        assertEquals(saved, PlayRules.shownPosition(file, file, saved))
                        assertTrue(PlayRules.shownPosition(file - 1, file, saved) <= saved)
                    }
                }
            }
        }
    }

    @Test
    fun `a start-on-sound take keeps its length when its wait is cut a frame off either way`() {
        val saving = 16_990L
        for (frameMs in listOf(-23L, 0L, 23L)) assertEquals(saving, shownLength(saving, saving + frameMs))
    }

    @Test
    fun `a file that is no longer the same sound shows its own length`() {
        // Trimmed elsewhere, or a head cut that never happened.
        assertEquals(12_000L, shownLength(listedMs = 16_990, fileMs = 12_000))
        assertEquals(19_400L, shownLength(listedMs = 16_990, fileMs = 19_400))
        // Never listed while saving: an earlier install's, or one left owed to a later start.
        assertEquals(17_020L, shownLength(listedMs = 0, fileMs = 17_020))
    }

    @Test
    fun `the seek row counts up to the card's length and reads 0 before the file opens`() {
        assertEquals(0L, PlayRules.shownPosition(0, playerMs = 0, lengthMs = 16_990))
        assertEquals(8_000L, PlayRules.shownPosition(8_000, playerMs = 17_036, lengthMs = 16_990))
        assertEquals(16_990L, PlayRules.shownPosition(17_010, playerMs = 17_036, lengthMs = 16_990))
        // A file that plays a little shorter than the card: at its end, the card's length.
        assertEquals(17_010L, PlayRules.shownPosition(16_990, playerMs = 16_990, lengthMs = 17_010))
    }
}
