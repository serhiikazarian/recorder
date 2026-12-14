package io.github.serhiikazarian.recorder

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What a recording sounds like, from YAMNet's scores (SoundTag.kt). */
class SoundTagTest {
    private val labels = Family.entries.flatMap { it.kinds.toList() } + "Inside, small room"

    /** One slice's scores: [heard] kinds at their score, every other kind 0. */
    private fun slice(vararg heard: Pair<String, Float>) =
        FloatArray(labels.size).also { s -> heard.forEach { (kind, score) -> s[labels.indexOf(kind)] = score } }

    private fun hearing(vararg slices: FloatArray) = Hearing(slices.toList(), labels)

    private fun Hearing.tag() = family()?.tag

    @Test
    fun everyKindIsOneOfYamnetsOwn() {
        val path = System.getProperty("yamnet.labels")
        assumeTrue("YAMNet's names are fetched by the build", path != null && File(path).exists())
        val own = File(path!!).readLines().map { it.trim() }.toSet()
        val missing = Family.entries.flatMap { it.kinds.toList() }.filter { it !in own }
        assertTrue("Not among YAMNet's ${own.size} names: $missing", missing.isEmpty())
    }

    @Test
    fun aVoiceComesBeforeTheInstrumentUnderIt() {
        val song = slice("Music" to 0.9f, "Singing" to 0.4f, "Acoustic guitar" to 0.5f)
        assertEquals(Family.SINGING, hearing(song, song).family())
        assertEquals(SoundTag.VOICE, hearing(song, song).tag())
    }

    @Test
    fun theFamilyFurthestOverItsBarWins() {
        // Speech's bar is 0.5, singing's 0.2: speech at 0.6 is 1.2 times over, singing at 0.3 is 1.5 times.
        assertEquals(Family.SINGING, hearing(slice("Speech" to 0.6f, "Singing" to 0.3f)).family())
        assertEquals(Family.SPEECH, hearing(slice("Speech" to 0.9f, "Humming" to 0.2f)).family())
    }

    @Test
    fun aFamilyScoresItsBestKindAveragedOverTheSlices() {
        val h = hearing(slice("Guitar" to 0.1f, "Strum" to 0.3f), slice("Guitar" to 0.1f))
        assertEquals(0.2f, h[Family.GUITAR], 1e-6f)
        assertEquals(Family.GUITAR, h.family())
        assertEquals(SoundTag.MUSIC, h.tag())
    }

    @Test
    fun withNoVoiceOrInstrumentItFallsToMusicNoiseThenSilence() {
        assertEquals(SoundTag.MUSIC, hearing(slice("Music" to 0.5f, "Piano" to 0.1f)).tag())
        assertEquals(SoundTag.NOISE, hearing(slice("Rustle" to 0.3f, "Silence" to 0.5f)).tag())
        assertEquals(SoundTag.SILENCE, hearing(slice("Silence" to 0.8f)).tag())
    }

    @Test
    fun withNothingClearTheBestGuessWins() {
        assertEquals(SoundTag.VOICE, hearing(slice("Speech" to 0.2f, "Rustle" to 0.03f)).tag())
        assertEquals(SoundTag.SILENCE, hearing(slice("Inside, small room" to 0.9f, "Silence" to 0.1f)).tag())
        assertNull(hearing(slice("Inside, small room" to 0.9f)).tag())
        assertNull(hearing().tag())
    }

    @Test
    fun aPartIsSungOrPlayedOnlyWhenTheOtherIsNotThere() {
        val unasked = { error("Its pitch is not asked when YAMNet is sure") }
        assertEquals(1f, hearing(slice("Whistling" to 0.5f)).played(unasked), 0f)
        assertEquals(1f, hearing(slice("Violin, fiddle" to 0.4f, "Music" to 0.9f)).played(unasked), 0f)
        assertEquals(0f, hearing(slice("Singing" to 0.3f, "Music" to 0.9f)).played(unasked), 0f)
    }

    @Test
    fun anUnclearPartLandsInBetweenItsPitchNudging() {
        // Violin twice over its bar, singing at it: two thirds played by YAMNet, three quarters of the say.
        val both = hearing(slice("Violin, fiddle" to 0.4f, "Singing" to 0.2f))
        assertEquals(0.5f, both.played { true }, 1e-6f)
        assertEquals(0.75f, both.played { false }, 1e-6f)
        // Music, no voice or instrument: half way, its pitch nudging.
        assertEquals(0.375f, hearing(slice("Music" to 0.9f)).played { true }, 1e-6f)
        assertEquals(0.625f, hearing(slice("Music" to 0.9f)).played { false }, 1e-6f)
        // Talk under its tag's bar is not clearly a voice, but no instrument is heard: sung, or a quarter played.
        assertEquals(0f, hearing(slice("Speech" to 0.3f)).played { true }, 1e-6f)
        assertEquals(0.25f, hearing(slice("Speech" to 0.3f)).played { false }, 1e-6f)
    }

    @Test
    fun aPartWithOnlyHissHasNothingInIt() {
        assertTrue(hearing(slice("White noise" to 0.6f, "Silence" to 0.4f)).heardNothing())
        assertTrue(hearing(slice("Guitar" to 0.1f, "Hum" to 0.3f)).heardNothing())
        assertFalse(hearing(slice("Acoustic guitar" to 0.3f, "White noise" to 0.6f)).heardNothing())
        assertFalse(hearing(slice("Singing" to 0.3f)).heardNothing())
        assertFalse(hearing(slice("Music" to 0.4f)).heardNothing())
    }

    @Test
    fun soundIsBroughtToYamnetsRateByAveraging() {
        val at48 = FloatArray(48_000) { if (it % 3 == 0) 0.3f else 0f }
        val at16 = atYamnetRate(at48, 48_000)
        assertEquals(16_000, at16.size)
        assertTrue(at16.all { kotlin.math.abs(it - 0.1f) < 1e-6f })
        assertEquals(22_050 * 16_000 / 44_100, atYamnetRate(FloatArray(22_050), 44_100).size)
    }

    @Test
    fun soundIsCutIntoWholeSlicesAndAShortEndIsFilledOrLeftOff() {
        assertEquals(2, yamnetSlices(FloatArray(YAMNET_SLICE + YAMNET_SLICE / 2)).size)
        assertEquals(1, yamnetSlices(FloatArray(YAMNET_SLICE + YAMNET_SLICE / 3)).size)
        val short = yamnetSlices(FloatArray(YAMNET_SLICE * 3 / 4) { 1f }).single()
        assertEquals(YAMNET_SLICE, short.size)
        assertEquals(0f, short.last())
        assertEquals(1, yamnetSlices(FloatArray(100)).size)
        assertTrue(yamnetSlices(FloatArray(0)).isEmpty())
    }
}
