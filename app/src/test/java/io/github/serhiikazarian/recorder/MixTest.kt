package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An overdub's mix: loudness, balance, the soft ceiling, and the backing put under the voice where it was heard. */
class MixTest {
    private fun loudness(vararg parts: Pair<Int, Float>) = Loudness().apply {
        parts.forEach { (count, size) -> repeat(count) { add(if (it % 2 == 0) size else -size) } }
    }

    @Test
    fun aClickNeverSetsTheLoudness() {
        val level = loudness(10_000 to 0.25f, 5 to 1f).level()
        assertEquals(0.25f, level, 0.001f)
    }

    @Test
    fun nothingAtAllHasNoLoudness() = assertEquals(0f, Loudness().level())

    @Test
    fun aQuietPartIsRaisedToItsLevelButNeverPastThirtyDecibels() {
        assertEquals(2f, gainTo(0.5f, 1f), 0.0001f)
        assertEquals(31.6f, gainTo(0.001f, 1f), 0.0001f)
        assertEquals(31.6f, gainTo(0f, 1f), 0.0001f)
    }

    @Test
    fun theBackingEndsUpAtFourFifthsOfTheVoice() {
        // A quiet clean voice and a loud backing.
        val (voice, backing) = partGains(0.05f, 0.9f)
        assertEquals(0.8f, 0.9f * backing / (0.05f * voice), 0.0001f)
    }

    @Test
    fun aLoudMixIsBroughtDownAndAQuietOneUp() {
        assertTrue(mixGain(1.6f) < 1f)
        assertTrue(mixGain(0.2f) > 1f)
    }

    @Test
    fun peaksRoundOffAndNeverClip() {
        assertEquals(0.5f, softClip(0.5f))
        assertEquals(-0.5f, softClip(-0.5f))
        var last = 0f
        for (x in listOf(0.8f, 0.9f, 1f, 2f, 10f)) {
            val y = softClip(x)
            assertTrue(y >= last && y <= 1f)
            assertEquals(-y, softClip(-x))
            last = y
        }
        assertTrue(mixSample(100f, 1f) <= Short.MAX_VALUE)
        assertTrue(mixSample(-100f, 1f) >= -Short.MAX_VALUE)
    }

    @Test
    fun untoldTheVoiceAndTheBackingStartTogether() {
        val clock = BackingClock(emptyList(), 48_000, 44_100)
        assertEquals(0.0, clock.at(0), 1e-9)
        assertEquals(44_100.0, clock.at(48_000), 1e-6)
    }

    @Test
    fun eachRunFollowsItsOwnAnchor() {
        // The first run started 30 ms into the backing (the speaker's delay); after a resume at 1 s of voice,
        // its frame 48 100 was heard under 2 s of the backing.
        val clock = BackingClock(listOf(Anchor(0, 4_800, 130_000), Anchor(48_000, 48_100, 2_000_000)), 48_000, 48_000)
        assertEquals(1_440.0, clock.at(0), 1e-6)
        assertEquals(1_440.0 + 47_999, clock.at(47_999), 1e-6)
        assertEquals(96_000.0, clock.at(48_100), 1e-6)
        assertEquals(95_900.0, clock.at(48_000), 1e-6)
    }

    @Test
    fun theBackingIsReadBetweenItsFramesAndSilentOutsideThem() {
        val half = Short.MAX_VALUE / 2 + 1
        val backing = Backing(ShortBuffer.wrap(shortArrayOf(0, half.toShort())), 1, 48_000, 2, loop = false)
        assertEquals(0.25f, backing.sample(0.5, 0), 0.0001f)
        assertEquals(0f, backing.sample(-1.0, 0))
        assertEquals(0f, backing.sample(2.0, 0))
        val looped = Backing(ShortBuffer.wrap(shortArrayOf(0, half.toShort())), 1, 48_000, 2, loop = true)
        assertEquals(0.5f, looped.sample(3.0, 0), 0.0001f)
    }

    @Test
    fun theBackingsLoudnessIsReadFromAShareOfItsSamples() {
        val steady = ShortArray(8_000) { if (it % 2 == 0) 8_192 else -8_192 }
        val backing = Backing(ShortBuffer.wrap(steady), 2, 48_000, 4_000, loop = false)
        assertEquals(0.25f, backing.level(), 0.001f)
    }

    @Test
    fun aMonoVoiceIsHeardOnBothSidesOfAStereoBacking() {
        val backing = Backing(ShortBuffer.wrap(shortArrayOf(8_192, -8_192)), 2, 48_000, 1, loop = false)
        val mixer = Mixer(1, backing, BackingClock(emptyList(), 48_000, 48_000), 1f to 1f)
        assertEquals(2, mixer.channels)
        val out = FloatArray(2)
        mixer.mix(ShortBuffer.wrap(shortArrayOf(16_384)), 0, 1, out)
        assertEquals(0.75f, out[0], 0.0001f)
        assertEquals(0.25f, out[1], 0.0001f)
    }

    @Test
    fun theNoteReadsBackAndLeavesOutALineCutShort() {
        val note = MixNote("content://media/external/audio/media/7", loop = true, wav = false)
        val anchor = Anchor(0, 4_800, 130_000)
        val text = note.head() + MixNote.anchorLine(anchor) + "48000 48100 20"
        assertEquals(note.copy(anchors = listOf(anchor)), MixNote.decode(text))
        assertNull(MixNote.decode("content://x\ntrue"))
    }
}
