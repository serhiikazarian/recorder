package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An overdub's mix: balance, the soft ceiling, and the backing put under the voice where it was heard. */
class MixTest {
    /** The voice from its frame [SECOND] on under the backing's start: past the take's own hushed start. */
    private val late = BackingClock(listOf(Anchor(0, SECOND, 0)), 48_000, 48_000)

    @Test
    fun aQuietPartIsRaisedToItsLevelButNeverPastThirtyDecibels() {
        assertEquals(2f, gainTo(0.5f, 1f), 0.0001f)
        assertEquals(31.6f, gainTo(0.001f, 1f), 0.0001f)
        assertEquals(31.6f, gainTo(0f, 1f), 0.0001f)
    }

    @Test
    fun aMusicTakeIsRaisedEvenlyToJustUnderTheTopButNeverLowered() {
        assertEquals(0.89f, 0.1f * raise(floatArrayOf(0.1f)), 0.0001f)
        assertEquals(1f, raise(floatArrayOf(1f)), 0.0001f)
        assertEquals(31.6f, raise(floatArrayOf(0f)), 0.0001f)
        // Its loudest moment stays clear of the soft ceiling: nothing of it is rounded off.
        assertEquals((0.89f * 32768).roundToInt().toShort(), mixSample(0.2f * raise(floatArrayOf(0.2f))))
    }

    @Test
    fun aKnockOrALonePluckDoesNotHoldTheRaiseBack() {
        // A minute of quiet playing with two knocks in it.
        val minute = FloatArray(700) { 0.1f }
        minute[10] = 0.9f
        minute[500] = 0.6f
        assertEquals(0.89f, 0.1f * raise(minute), 0.0001f)
        // A long take passes over 1 chunk in 1,000, and no more.
        val hour = FloatArray(42_000) { if (it % 1_000 == 0) 0.9f else 0.1f }
        assertEquals(0.89f, 0.1f * raise(hour), 0.0001f)
        hour[1] = 0.9f
        assertEquals(1f, raise(hour), 0.0001f)
    }

    @Test
    fun partAndBackingTogetherComeOutUnderANormalTakeAtSerjsBalance() {
        for ((voice, backing) in listOf(0.05f to 0.3f, 0.01f to 0.05f)) {
            val (v, b) = gains(voice, backing)
            assertEquals(NORMAL_TAKE * OVERDUB_TRIM, hypot(voice * v, backing * b), 0.0001f)
            assertEquals(PART_OVER_BACKING, voice * v / (backing * b), 0.001f)
        }
    }

    @Test
    fun aPartTooQuietToRaiseAllTheWayStillSitsOnTop() {
        // 40 dB under a normal take: raised by the most allowed, 30 dB, and the backing brought under it.
        val (v, b) = gains(0.002f, 0.3f)
        assertEquals(31.6f, v, 0.01f)
        assertEquals(PART_OVER_BACKING, 0.002f * v / (0.3f * b), 0.001f)
    }

    @Test
    fun aQuietBackingIsNeverRaisedThePartComesDownToItInstead() {
        // A backing at 0.01 would need raising to sit under a full part at its balance: it stays, the part comes down.
        val (v, b) = gains(0.1f, 0.01f)
        assertEquals(1f, b, 0f)
        assertEquals(PART_OVER_BACKING, 0.1f * v / 0.01f, 0.001f)
    }

    @Test
    fun withNoBackingThePartIsRaisedAsBefore() {
        val (v, b) = gains(0.02f, 0f)
        assertEquals(NORMAL_TAKE * OVERDUB_TRIM / hypot(1f, 1f / PART_OVER_BACKING), 0.02f * v, 1e-4f)
        assertEquals(1f, b, 0f)
    }

    @Test
    fun aPartPlayedOnTheSongsOwnPitchesStandsOutLessThanOneInItsGaps() {
        val song = doubleArrayOf(0.0, 4.0, 4.0, 1.0, 0.5, 0.25, 0.0)
        // Shaped like the song and 4 times its power: 6 dB over it, as plain power says.
        assertEquals(6.02f, standsOver(DoubleArray(7) { song[it] * 4 }, song), 0.01f)
        // As much power where the song is quiet stands further out; where it has none, the ear's smear caps it.
        val inAGap = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 39.0)
        assertEquals(10 * log10(39 / (9.75 * 1e-3)).toFloat(), standsOver(inAGap, song), 0.01f)
        assertTrue(standsOver(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 39.0, 0.0, 0.0), song) > 6.02f + 10)
        assertEquals(Float.POSITIVE_INFINITY, standsOver(song, DoubleArray(7)))
    }

    @Test
    fun aTakeWithNothingInItKeepsTheBacking() {
        val (_, b) = gains(0f, 0.3f)
        val normal = NORMAL_TAKE * OVERDUB_TRIM / hypot(1f, 1f / PART_OVER_BACKING)
        assertEquals(normal / PART_OVER_BACKING, 0.3f * b, 1e-4f)
    }

    @Test
    fun aPartPlayedOverTheSpeakersCopyIsRaisedToItsBalance() {
        // A backing at 0.5 heard on the speaker at 0.3; a part at 0.1 played over the first chunk, the second empty.
        val frames = 4_096
        val tone = { n: Int, hz: Double -> sin(2 * PI * hz * n / 48_000) }
        val played = ShortArray(2 * frames) { (16_384 * tone(it, 440.0)).toInt().toShort() }
        val backing = Backing(ShortBuffer.wrap(played), 1, 48_000, 2L * frames, loop = false)
        val chunks = List(2) { c ->
            val voice = ShortArray(frames) {
                val n = c * frames + it
                (0.3 * played[n] + if (c == 0) 3_277 * tone(n, 1_250.0) else 0.0).roundToInt().toShort()
            }
            Chunk(SECOND + c.toLong() * frames, frames, ShortBuffer.wrap(voice))
        }
        val part = Mixer(1, backing, late, 1f to 0f, listOf(Bleed(0, floatArrayOf(0.3f))))
        val (voiceGain, backingGain) = balance(chunks, part)
        // The part, where it sounds (its empty chunk left out), over the backing there, each in its own pitches.
        val bands = { hz: Double, size: Float ->
            heard(FloatArray(frames) { size * tone(it, hz).toFloat() }, 1, 48_000).bands
        }
        val over = standsOver(bands(1_250.0, 0.1f * voiceGain), bands(440.0, 0.5f * backingGain))
        assertEquals(20 * log10(PART_OVER_BACKING) + PLAYED_OVER_DB, over, 0.2f)
        // Sung, in the backing's gaps (a pitch it lacks): the part comes down 6 to 11 dB, the backing back a little.
        val back = Lead(played = 0f).songBackDb()
        val (sungGain, sungBacking) = balance(chunks, part, Lead(played = 0f))
        val down = 20 * log10(voiceGain / sungGain)
        assertTrue(down >= 6f - 1e-4f && down <= 11f + 1e-4f)
        assertEquals(PLAYED_OVER_DB + back, 20 * log10(sungBacking / backingGain), 1e-3f)
        // Half played, YAMNet unsure: the two leads blended, still over the song, so only the song comes down, half
        // as much less.
        val (halfGain, halfBacking) = balance(chunks, part, Lead(played = 0.5f))
        assertEquals(voiceGain, halfGain, 1e-6f)
        assertEquals((PLAYED_OVER_DB - down + back) / 2, 20 * log10(sungBacking / halfBacking), 1e-3f)
    }

    @Test
    fun aSungPartNeverRaisesAQuietSongPastItsOwnLevel() {
        // A song at -60 dBFS, a part at 0.1 sung over it: the song stays as it was, never brought back over it.
        val frames = 4_096
        val tone = { n: Int, size: Double -> (size * 32_768 * sin(2 * PI * 440.0 * n / 48_000)).roundToInt().toShort() }
        val backing =
            Backing(ShortBuffer.wrap(ShortArray(frames) { tone(it, 0.001) }), 1, 48_000, frames.toLong(), false)
        val take = listOf(Chunk(SECOND, frames, ShortBuffer.wrap(ShortArray(frames) { tone(it * 3, 0.1) })))
        assertEquals(1f, balance(take, Mixer(1, backing, late, 1f to 0f), Lead(played = 0f)).second, 0f)
    }

    @Test
    fun aTakeWithNothingHeardInItLeavesTheSongAsItIs() {
        // Hiss at -60 dBFS, where YAMNet hears nothing played, over a song at 0.5: both as they were.
        val frames = 4_096
        val tone = { n: Int, size: Double -> (size * 32_768 * sin(2 * PI * 440.0 * n / 48_000)).roundToInt().toShort() }
        val backing = Backing(ShortBuffer.wrap(ShortArray(frames) { tone(it, 0.5) }), 1, 48_000, frames.toLong(), false)
        val take = { size: Double ->
            listOf(Chunk(SECOND, frames, ShortBuffer.wrap(ShortArray(frames) { tone(it * 7, size) })))
        }
        val part = Mixer(1, backing, late, 1f to 0f)
        assertEquals(1f to 1f, balance(take(0.001), part, Lead(presence = 0f)))
        // Loud, still nothing heard in it: as it was too.
        assertEquals(1f to 1f, balance(take(0.1), part, Lead(presence = 0f)))
        // Without YAMNet's word it is raised all the way, as ever; half sure, each gain half its dB.
        assertEquals(31.6f, balance(take(0.001), part).first, 0.01f)
        val (voiceGain, backingGain) = balance(take(0.1), part)
        val (halfGain, halfBacking) = balance(take(0.1), part, Lead(presence = 0.5f))
        assertEquals(sqrt(voiceGain), halfGain, 1e-5f)
        assertEquals(sqrt(backingGain), halfBacking, 1e-5f)
    }

    @Test
    fun aPartOfSharpHitsLeadsTheSongLess() {
        // One click a chunk, its peak some 36 dB over its loudness, over a tone: played, it leads by 15 less 6 dB; sung,
        // the song comes back a little.
        val frames = 4_096
        val song = ShortArray(2 * frames) { (16_384 * sin(2 * PI * 440.0 * it / 48_000)).roundToInt().toShort() }
        val backing = Backing(ShortBuffer.wrap(song), 1, 48_000, 2L * frames, loop = false)
        val click = ShortArray(frames) { (if (it == 100) 16_384 else 0).toShort() }
        val clicks = List(2) { c -> Chunk(SECOND + c * frames, frames, ShortBuffer.wrap(click.copyOf())) }
        val part = Mixer(1, backing, late, 1f to 0f)
        val (_, sungBacking) = balance(clicks, part, Lead(played = 0f))
        val (_, playedBacking) = balance(clicks, part)
        assertEquals(
            PLAYED_OVER_DB - 6f + Lead(played = 0f).songBackDb(),
            20 * log10(sungBacking / playedBacking),
            1e-3f,
        )
    }

    @Test
    fun aPartsPausesDoNotMakeItSeemQuieter() {
        // Played all through: as loud as its average.
        assertEquals(0.1f, soundingLevel(DoubleArray(10) { 0.01 }), 0.0001f)
        // The same part with as long again of pauses, room hiss 40 dB under it: as loud as before.
        assertEquals(0.1f, soundingLevel(DoubleArray(20) { if (it % 2 == 0) 0.01 else 1e-6 }), 0.0001f)
        // Quieter phrases among loud ones still count.
        assertEquals(sqrt(0.0055f), soundingLevel(doubleArrayOf(0.01, 0.001, 0.01, 0.001)), 0.0001f)
        assertEquals(0f, soundingLevel(DoubleArray(4)))
    }

    @Test
    fun theOriginalPassesSampleForSample() {
        for (sample in listOf(-30_000, -1, 0, 1, 12_345, 31_000)) {
            assertEquals(sample.toShort(), mixSample(sample / 32768f))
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
        assertEquals(Short.MAX_VALUE, mixSample(100f))
        assertEquals(Short.MIN_VALUE, mixSample(-100f))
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
        val reference = backing.reference(BackingClock(emptyList(), 48_000, 48_000), -1, 3)
        assertEquals(3, reference.size)
        assertEquals(0f, reference[0], 0f)
        assertEquals(0f, reference[1], 0.0001f)
        assertEquals(0.25f, reference[2], 0.0001f)
    }

    @Test
    fun eachRunsBackingMovesToWhereItWasHeard() {
        // A pause ended at frame 1,000; the speaker's copy came 100 frames late before it, 30 after.
        val clock = BackingClock(listOf(Anchor(1_000, 1_000, 0)), 48_000, 48_000)
        assertEquals(listOf(0L, 1_000L), clock.runs)
        val heard = clock.heard(listOf(-100, -30))
        assertEquals(clock.at(400), heard.at(500), 0.0)
        assertEquals(clock.at(1_470), heard.at(1_500), 0.0)
    }

    @Test
    fun aMonoVoiceIsHeardOnBothSidesOfAStereoBacking() {
        val backing = Backing(ShortBuffer.wrap(shortArrayOf(8_192, -8_192)), 2, 48_000, 1, loop = false)
        val mixer = Mixer(1, backing, late, 1f to 1f)
        assertEquals(2, mixer.channels)
        val out = FloatArray(2)
        mixer.mix(Chunk(SECOND, 1, ShortBuffer.wrap(shortArrayOf(16_384))), out)
        assertEquals(0.75f, out[0], 0.0001f)
        assertEquals(0.25f, out[1], 0.0001f)
    }

    @Test
    fun theNoteReadsBackAndLeavesOutALineCutShort() {
        val note = MixNote("content://media/external/audio/media/7", loop = true, wav = false)
        val anchor = Anchor(0, 4_800, 130_000)
        val text = note.head() + MixNote.anchorLine(anchor) + "48000 48100 20"
        assertEquals(note.copy(anchors = listOf(anchor)), MixNote.decode(text))
        val volume = Volume(48_000, -18.5f)
        val withVolume = note.head() + MixNote.volumeLine(volume) + MixNote.anchorLine(anchor)
        assertEquals(note.copy(anchors = listOf(anchor), volumes = listOf(volume)), MixNote.decode(withVolume))
        assertNull(MixNote.decode("content://x\ntrue"))
        val music = MixNote.music(wav = true)
        assertEquals(music, MixNote.decode(music.head()))
        assertTrue(music.alone && !note.alone)
    }

    @Test
    fun theSpeakersCopyFollowsTheVolumeButtonsAndTheirKnockIsHushed() {
        // Turned down 6 dB (to half) a second in.
        val clock = BackingClock(emptyList(), 48_000, 48_000, listOf(Volume(0, -12f), Volume(48_000, -18.0206f)))
        assertEquals(1f, clock.speaker(47_999), 0.0001f)
        assertEquals(0.5f, clock.speaker(48_000), 0.001f)
        assertEquals(1f, BackingClock(emptyList(), 48_000, 48_000).speaker(48_000))
        // At the start, and around the press from 0.1 s before to 0.25 s after, the voice is silent.
        assertEquals(0f, clock.kept(0))
        assertEquals(1f, clock.kept(12_001))
        assertEquals(0f, clock.kept(48_000))
        assertEquals(1f, clock.kept(48_000 - 4_801))
        assertEquals(1f, clock.kept(48_000 + 12_001))
    }

    @Test
    fun workSpreadOverTheCoresComesBackInItsOrder() {
        val chunks = List(1_000) { it }
        assertEquals(chunks.map { it * it }, chunks.onCores { it * it })
    }

    @Test
    fun aMusicTakeWrittenAheadIsKeptOnlyWithinHalfADecibel() {
        assertTrue(levelsAgree(2f, 2f))
        // 0.4 dB either way is kept; 0.6 dB is written again whole.
        assertTrue(levelsAgree(2f * 1.047f, 2f))
        assertTrue(levelsAgree(2f, 2f * 1.047f))
        assertFalse(levelsAgree(2f * 1.072f, 2f))
        assertFalse(levelsAgree(1f, 2f))
    }
}

private const val SECOND = 48_000L
