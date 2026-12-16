package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

/** An overdub part's lead over its song, by what YAMNet heard in both (Lead.kt). */
class LeadTest {
    private val labels = Family.entries.flatMap { it.kinds.toList() }

    /** What YAMNet heard: [heard] kinds at their score, every other kind 0. */
    private fun hearing(vararg heard: Pair<String, Float>): Hearing {
        val scores = FloatArray(labels.size)
        heard.forEach { (kind, score) -> scores[labels.indexOf(kind)] = score }
        return Hearing(listOf(scores), labels)
    }

    private val guitar = hearing("Acoustic guitar" to 0.6f)
    private val piano = hearing("Piano" to 0.6f)

    @Test
    fun aSungPartComesDownEightDecibelsAndUpToFiveMoreInTheSongsGaps() {
        assertEquals(8f, sungTrimDb(2f), 0f)
        assertEquals(10.5f, sungTrimDb(6f), 1e-4f)
        assertEquals(13f, sungTrimDb(12f), 0f)
        // Over a song silent where the part sounds: no gaps to tell, so never "not a number", which stops a save.
        assertEquals(8f, sungTrimDb(Float.POSITIVE_INFINITY - Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun theTableSungToPlayed() {
        // Sung over a voice, as in 4.95; over instruments 2 dB further down; played 15 dB over, nudged.
        assertEquals(-8f, Lead(played = 0f).db(2f), 0f)
        assertEquals(-15f, Lead(played = 0f, songPlayed = 1f).db(12f), 1e-5f)
        assertEquals(15f, Lead().db(2f), 0f)
        assertEquals(17f, Lead(nudge = 2f).db(2f), 0f)
        // Played over instruments: 2 dB further over; half of it over a song half instruments.
        assertEquals(17f, Lead(songPlayed = 1f).db(2f), 0f)
        assertEquals(16f, Lead(songPlayed = 0.5f).db(2f), 0f)
        // A drum kit's peaks: 6 dB less; a guitar's, none.
        assertEquals(9f, Lead().db(2f, crest = 30f), 1e-5f)
        assertEquals(15f, Lead().db(2f, crest = 15f), 0f)
        // Half played: half of each, in dB.
        assertEquals(3.5f, Lead(played = 0.5f).db(2f), 1e-5f)
    }

    @Test
    fun theSongComesBackALittleUnderASungPartOnly() {
        assertEquals(3f, Lead(played = 0f).songBackDb(), 0f)
        assertEquals(1.5f, Lead(played = 0.5f).songBackDb(), 0f)
        // Played: exactly none, so its mix stays sample for sample (SoundPrintTest's "played").
        assertEquals(0f, Lead().songBackDb(), 0f)
    }

    @Test
    fun aSpikyPartComesDownByHowFarItsPeaksStandOut() {
        assertEquals(0f, spikyCutDb(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0f, spikyCutDb(18f), 0f)
        assertEquals(3f, spikyCutDb(22f), 1e-5f)
        assertEquals(6f, spikyCutDb(40f), 0f)
    }

    @Test
    fun aVoiceOverInstrumentsComesDownFurtherThanOverAVoice() {
        assertEquals(1f, Lead.of(0f, part = null, song = guitar).songPlayed, 1e-6f)
        assertEquals(0f, Lead.of(0f, part = null, song = hearing("Singing" to 0.6f)).songPlayed, 1e-6f)
        val both = hearing("Singing" to 0.4f, "Acoustic guitar" to 0.4f)
        assertEquals(-9f, Lead.of(0f, part = null, song = both).db(2f), 1e-5f)
    }

    @Test
    fun anInstrumentIsNudgedOnlyOverASongWithoutIt() {
        val nudge = { part: Hearing, song: Hearing? -> Lead.of(1f, part, song).nudge }
        assertEquals(2f, nudge(piano, guitar), 1e-5f)
        assertEquals(0f, nudge(piano, piano), 1e-5f)
        assertEquals(0f, nudge(guitar, piano), 1e-5f)
        assertEquals(3f, nudge(hearing("Bass guitar" to 0.6f), guitar), 1e-5f)
        assertEquals(0f, nudge(hearing("Drum kit" to 0.6f), guitar), 1e-5f)
        // Piano and guitar heard alike in the part: half the piano's.
        assertEquals(1f, nudge(hearing("Piano" to 0.6f, "Acoustic guitar" to 0.6f), guitar), 1e-5f)
    }

    @Test
    fun aTakeIsOnlyAsPresentAsYamnetIsSureOfIt() {
        assertEquals(1f, Lead.of(1f, part = guitar, song = null).presence, 0f)
        assertEquals(0f, Lead.of(1f, part = hearing("White noise" to 0.6f), song = null).presence, 0f)
        // A guitar at a quarter of its bar: half there.
        assertEquals(0.5f, Lead.of(1f, part = hearing("Guitar" to 0.05f), song = null).presence, 1e-6f)
        // Without YAMNet: as before it.
        assertEquals(Lead(played = 0f), Lead.of(0f, part = null, song = null))
    }
}
