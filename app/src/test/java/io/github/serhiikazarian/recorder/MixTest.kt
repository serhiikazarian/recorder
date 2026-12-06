package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(0.8f, 0.9f / (0.05f * voiceGain(0.05f, 0.9f)), 0.0001f)
        // Nothing sung: the voice stays as it was.
        assertEquals(1f, voiceGain(0f, 0.9f))
    }

    @Test
    fun onlySingingCountsNeverHissOrTheSpeakersLeftover() {
        assertTrue(sung(1e-3, 1e-3))
        assertFalse(sung(1e-6, 0.0))
        assertFalse(sung(1e-3, 2e-2))
    }

    @Test
    fun aVoiceSungOverTheSpeakersCopyIsRaisedToItsBalance() {
        // A backing at 0.5 heard on the speaker at 0.3; a voice at 0.1 sung over the first chunk, the second empty.
        val frames = 4_096
        val tone = { n: Int, hz: Double -> sin(2 * PI * hz * n / 48_000) }
        val played = ShortArray(2 * frames) { (16_384 * tone(it, 440.0)).toInt().toShort() }
        val backing = Backing(ShortBuffer.wrap(played), 1, 48_000, 2L * frames, loop = false)
        val chunks = List(2) { c ->
            val voice = ShortArray(frames) {
                val n = c * frames + it
                (0.3 * played[n] + if (c == 0) 3_277 * tone(n, 1_250.0) else 0.0).roundToInt().toShort()
            }
            Chunk(c.toLong() * frames, frames, ShortBuffer.wrap(voice))
        }
        val clock = BackingClock(emptyList(), 48_000, 48_000)
        val (voiceGain, _) = mixGains(chunks, 1, backing, clock, listOf(Bleed(0, floatArrayOf(0.3f))))
        assertEquals(0.5f / 0.8f / 0.1f, voiceGain, 0.15f)
    }

    @Test
    fun theMixGoesBackToTheBackingsOwnLoudness() {
        assertEquals(1f, mixGain(0.6f, 0.6f), 0.0001f)
        assertTrue(mixGain(1.2f, 0.6f) < 1f)
        assertEquals(0.71f / 0.2f, mixGain(0.2f, 0f), 0.001f)
    }

    @Test
    fun theOriginalPassesSampleForSample() {
        for (sample in listOf(-30_000, -1, 0, 1, 12_345, 31_000)) {
            assertEquals(sample.toShort(), mixSample(sample / 32768f, 1f))
        }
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
        assertEquals(Short.MAX_VALUE, mixSample(100f, 1f))
        assertEquals(Short.MIN_VALUE, mixSample(-100f, 1f))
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
    fun atTheSameRateTheBackingIsReadOnWholeFrames() {
        // 10 µs into the backing is half a frame at 48 kHz: read on a whole one, never between two.
        val clock = BackingClock(listOf(Anchor(0, 0, 10)), 48_000, 48_000)
        assertEquals(clock.at(100), Math.rint(clock.at(100)), 0.0)
    }

    @Test
    fun theReferenceIsTheBackingsChannelsAsOne() {
        val backing = Backing(ShortBuffer.wrap(shortArrayOf(8_192, -8_192, 16_384, 0)), 2, 48_000, 2, loop = false)
        val reference = backing.reference(BackingClock(emptyList(), 48_000, 48_000), 0, 2)
        assertEquals(2 + 2 * BLEED_MARGIN, reference.size)
        assertEquals(0f, reference[BLEED_MARGIN], 0.0001f)
        assertEquals(0.25f, reference[BLEED_MARGIN + 1], 0.0001f)
    }

    @Test
    fun aMonoVoiceIsHeardOnBothSidesOfAStereoBacking() {
        val backing = Backing(ShortBuffer.wrap(shortArrayOf(8_192, -8_192)), 2, 48_000, 1, loop = false)
        val mixer = Mixer(1, backing, BackingClock(emptyList(), 48_000, 48_000), 1f to 1f)
        assertEquals(2, mixer.channels)
        val out = FloatArray(2)
        mixer.mix(Chunk(0, 1, ShortBuffer.wrap(shortArrayOf(16_384))), out)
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
