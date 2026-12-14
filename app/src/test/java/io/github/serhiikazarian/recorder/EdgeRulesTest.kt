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

    /** Counted on the empty stretch itself, before the half second kept (Serj: "more than couple of seconds"). */
    @Test
    fun twoSecondsOrLessIsNotAnEmptyEnd() {
        assertEquals(0L, emptyEdgeMs(levels(30 to silence, 40 to voice), sounding = null))
        assertEquals(0L, emptyEdgeMs(levels(40 to silence, 40 to voice), sounding = null))
        assertEquals(2_050L - PRE_ROLL_MS, emptyEdgeMs(levels(41 to silence, 40 to voice), sounding = null))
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
