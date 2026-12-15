package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long a recording's empty ends are ([emptyEdgeMs]): blocks of [EDGE_BLOCK_MS], slices [EDGE_HOP_MS] apart. */
class EdgeRulesTest {
    private val silence = -80.0
    private val noise = -30.0
    private val voice = -20.0

    /** Blocks inward from an end: each pair is how many blocks, at what level. */
    private fun levels(vararg runs: Pair<Int, Double>) =
        runs.flatMap { (count, db) -> List(count) { db } }.toDoubleArray()

    @Test
    fun silenceBeforeTheSoundIsEmptyUntilHalfASecondBeforeIt() {
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(levels(60 to silence, 40 to voice), sounding = null))
    }

    /** Counted on the empty stretch itself, before the half second kept. */
    @Test
    fun aSecondAndAHalfOrLessIsNotAnEmptyEnd() {
        assertEquals(0L, emptyEdgeMs(levels(20 to silence, 40 to voice), sounding = null))
        assertEquals(0L, emptyEdgeMs(levels(30 to silence, 40 to voice), sounding = null))
        assertEquals(1_550L - PRE_ROLL_MS, emptyEdgeMs(levels(31 to silence, 40 to voice), sounding = null))
    }

    /**
     * Serj's take (4.93 to 4.97 showed only its end): the record tap's knock, then silence, then music. YAMNet hears
     * the knock's slice as a drum, but the next slice is silent, so the knock is not where the sound begins.
     */
    @Test
    fun theRecordTapsKnockDoesNotStartTheSound() {
        val start = levels(3 to -15.0, 57 to silence, 60 to voice)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { it == 0 || it >= 6 }))
    }

    /**
     * Serj's take in 5.15, its levels as read from the file: two hushed blocks, four quiet seconds, the voice from
     * 4.25 s to 8.4 s, then three quiet seconds. YAMNet heard the voice in two slices running only as read from the
     * end, so the start showed no red. Heard in no two slices running, the level decides.
     */
    @Test
    fun aVoiceYamnetHearsInNoTwoSlicesRunningIsStillTheSound() {
        val take = levels(2 to -180.0, 83 to -55.0, 83 to -14.0, 61 to -55.0)
        assertEquals(4_250L - PRE_ROLL_MS, emptyEdgeMs(take, sounding = { it % 2 == 0 }))
        assertEquals(4_250L - PRE_ROLL_MS, emptyEdgeMs(take, sounding = { false }))
        assertEquals(3_050L - PRE_ROLL_MS, emptyEdgeMs(take.reversedArray(), sounding = { true }))
    }

    /** The knock is not the sound when the level alone decides either. */
    @Test
    fun theKnockIsNoSoundByLevelAlone() {
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(levels(3 to -15.0, 57 to -60.0, 60 to voice), sounding = null))
    }

    /** Away from the knock, a short first word before a pause is sound: "Okay." ... then the talk. */
    @Test
    fun aShortWordBeforeAPauseIsSound() {
        val start = levels(60 to silence, 8 to voice, 24 to silence, 60 to voice)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = null))
    }

    /** Music that starts just after the knock is still where the sound begins, not the knock. */
    @Test
    fun musicRightAfterTheKnockIsNoEmptyEnd() {
        val start = levels(3 to -15.0, 7 to silence, 60 to voice)
        assertEquals(0L, emptyEdgeMs(start, sounding = { true }))
    }

    @Test
    fun noiseYamnetDoesNotHearAsAVoiceOrMusicIsEmptyToo() {
        // Rustle from 1 to 2 s, the voice from 3 s: slices 2 and 3 hold the rustle, 6 on the voice.
        val edge = levels(20 to silence, 20 to noise, 20 to silence, 40 to voice)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(edge, sounding = { it >= 6 }))
        // Without YAMNet, the rustle is the sound.
        assertEquals(0L, emptyEdgeMs(edge, sounding = null))
    }

    @Test
    fun theSoundBeginsAtItsFirstLoudBlockInsideASlice() {
        assertEquals(3_250L - PRE_ROLL_MS, emptyEdgeMs(levels(65 to silence, 40 to voice), sounding = { it >= 6 }))
    }

    @Test
    fun anEndWithNothingLoudInItIsNotEmptyButUnknown() {
        assertEquals(0L, emptyEdgeMs(levels(200 to silence), sounding = null))
        assertEquals(0L, emptyEdgeMs(DoubleArray(0), sounding = null))
    }

    @Test
    fun aRecordingThatStartsWithItsSoundHasNoEmptyEnd() {
        assertEquals(0L, emptyEdgeMs(levels(100 to voice, 10 to silence), sounding = { true }))
    }

    /**
     * Serj's live take (5.05): a room's hiss before the voice, a little uneven, and the file's first moment near
     * silent, as a recording's very first or last moment can be. That moment is not the room: weighed against it,
     * the hiss was sound, and nothing at the start showed as empty.
     */
    @Test
    fun aMomentsHushIsNotTheRoom() {
        val hiss = DoubleArray(60) { if (it % 2 == 0) -52.0 else -47.0 }
        val start = levels(1 to -90.0) + hiss + levels(80 to -25.0)
        assertEquals(3_050L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { it >= 6 }))
    }

    @Test
    fun aSoftIntroRightAfterTheTapIsNotTheRoom() {
        // Music within a third of a second of Record, softly at first: the intro is sound, not the room.
        assertEquals(0L, emptyEdgeMs(levels(6 to silence, 40 to -35.0, 100 to voice), sounding = { true }))
    }

    /**
     * Serj's live take, still unmarked in 5.06: mumbling before and after the voice, louder than the room but ten
     * times shorter on the waveform, which YAMNet may hear as a voice. It is the empty end Serj would cut (Serj: "It's
     * all visible on the waveform").
     */
    @Test
    fun mumblingFarUnderTheVoiceIsEmpty() {
        val start = levels(10 to -60.0, 50 to -48.0, 80 to -22.0)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { true }))
    }

    @Test
    fun aSteadyRoomIsTheQuietToBeatNotSilence() {
        // A fan at -45 dB: the voice is over it, the fan is not a sound.
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(levels(60 to -45.0, 40 to voice), sounding = null))
    }

    /**
     * A take's end, read from the end inward: a second of silence after a last chord ringing out for two seconds.
     * YAMNet hears the ring as the guitar, but 20 dB under the chord it shows flat, and is silence too.
     */
    @Test
    fun aLastChordsDyingRingIsSilence() {
        val ring = DoubleArray(40) { -50.0 + it * 0.75 } // from -50 dB at the silence up to -20.75 at the chord
        val end = levels(20 to silence) + ring + levels(40 to -15.0)
        // Under -35 dB (20 under the chord): the first 20 ring blocks, after the second of silence.
        assertEquals(2_000L - PRE_ROLL_MS, emptyEdgeMs(end, sounding = { true }))
    }

    /** Serj, 4.99: "start suggestion proposed to cut too much". A soft opening less than 20 dB under is sound. */
    @Test
    fun aSoftOpeningUnderALoudChorusIsNotSilence() {
        val start = levels(60 to silence, 100 to -28.0, 200 to -10.0)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { it >= 6 }))
    }

    /**
     * Serj's take in 5.00's making: a voice starts softly at 3 s, but YAMNet is sure of it only from 5 s. The sound
     * began with its soft first moments, right before, not where YAMNet became sure.
     */
    @Test
    fun theSoundBeganWithTheLoudBlocksRightBeforeYamnetWasSure() {
        val start = levels(60 to silence, 40 to -30.0, 60 to -15.0)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { it >= 10 }))
    }

    /** A short pause inside the sound is bridged; a second of silence is not. */
    @Test
    fun onlyAShortPauseIsBridged() {
        val pause = levels(60 to silence, 20 to -20.0, 4 to silence, 60 to -15.0)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(pause, sounding = { it >= 8 }))
        val apart = levels(60 to silence, 20 to -20.0, 20 to silence, 60 to -15.0)
        assertEquals(5_000L - PRE_ROLL_MS, emptyEdgeMs(apart, sounding = { it >= 10 }))
    }

    /** Serj: no "micro endings and micro beginnings", no "1,5 second parts": 3% of the recording, 3 to 5 s. */
    @Test
    fun onlyAnEndOfSomeSizeIsMarked() {
        assertFalse(worthMarking(1_500, durationMs = 10_000))
        assertFalse(worthMarking(2_900, durationMs = 10_000))
        assertTrue(worthMarking(3_000, durationMs = 10_000))
        assertFalse(worthMarking(2_200, durationMs = 142_000))
        assertTrue(worthMarking(4_300, durationMs = 142_000))
        assertFalse(worthMarking(4_900, durationMs = 600_000))
        assertTrue(worthMarking(5_000, durationMs = 600_000))
        assertFalse(worthMarking(0, durationMs = 10_000))
    }
}
