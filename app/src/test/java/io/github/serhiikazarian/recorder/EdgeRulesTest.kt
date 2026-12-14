package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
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
     * Serj's take (4.93 to 4.97 showed only its end): the record tap's knock, then silence, then music. YAMNet hears the
     * knock's slice as a drum, but the next slice is silent, so the knock is not where the sound begins.
     */
    @Test
    fun theRecordTapsKnockDoesNotStartTheSound() {
        val start = levels(3 to -15.0, 57 to silence, 60 to voice)
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(start, sounding = { it == 0 || it >= 6 }))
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
    fun anEndWithNothingInItIsNotEmptyButUnknown() {
        assertEquals(0L, emptyEdgeMs(levels(200 to silence), sounding = null))
        assertEquals(0L, emptyEdgeMs(levels(60 to silence, 40 to noise), sounding = { false }))
        assertEquals(0L, emptyEdgeMs(DoubleArray(0), sounding = null))
    }

    @Test
    fun aRecordingThatStartsWithItsSoundHasNoEmptyEnd() {
        assertEquals(0L, emptyEdgeMs(levels(100 to voice, 10 to silence), sounding = { true }))
    }

    @Test
    fun aSteadyRoomIsTheQuietToBeatNotSilence() {
        // A fan at -45 dB: the voice is over it, the fan is not a sound.
        assertEquals(3_000L - PRE_ROLL_MS, emptyEdgeMs(levels(60 to -45.0, 40 to voice), sounding = null))
    }
}
