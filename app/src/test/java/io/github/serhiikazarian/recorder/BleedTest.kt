package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speaker's copy of the backing in an overdub's voice, worked out and taken back out (2.70). */
class BleedTest {
    private val frames = 4_096

    /** Stretches of a noisy backing, and of a voice made from them by [heard]: frame, reference -> sample. */
    private fun stretches(heard: (Int, FloatArray, Random) -> Float): List<Stretch> {
        val random = Random(7)
        return List(6) {
            val reference = FloatArray(frames + 2 * BLEED_MARGIN) { random.nextFloat() - 0.5f }
            Stretch(FloatArray(frames) { n -> heard(n, reference, random) }, reference)
        }
    }

    private fun power(values: List<Float>) = sqrt(values.sumOf { it.toDouble() * it } / values.size)

    @Test
    fun theSpeakersCopyIsFoundAndTakenOut() {
        // 37 frames late, softened by the little speaker, a third as loud, under a quiet voice.
        val all = stretches { n, r, random ->
            val at = n + BLEED_MARGIN + 37
            0.3f * (0.6f * r[at] + 0.3f * r[at + 1] + 0.1f * r[at + 2]) + 0.01f * (random.nextFloat() - 0.5f)
        }
        assertTakenOut(all)
    }

    @Test
    fun theSpeakersRingIsTakenOutToo() {
        // Heard 37 frames after the speaker played it, each sound ringing on for 24 frames: earlier backing, fading.
        val all = stretches { n, r, _ ->
            val at = n + BLEED_MARGIN - 37
            (0 until 24).sumOf { k -> 0.3 * 0.85.pow(k) * r[at - k] }.toFloat()
        }
        assertTakenOut(all)
    }

    @Test
    fun aCopyLongLateUnderStrummedChordsIsFound() {
        // Chords strummed twice a second, a third as loud on the speaker, 36 ms late (Serj's phone), under a part.
        val random = Random(7)
        val strum = { at: Int ->
            val notes = if (at / 48_000 % 2 == 0) listOf(220.0, 277.2, 329.6) else listOf(196.0, 246.9, 293.7)
            val pick = (random.nextFloat() - 0.5f) * 0.6f * exp(-at.mod(24_000) / 400f)
            notes.sumOf { sin(2 * PI * it * at / 48_000) }.toFloat() / 3 + pick
        }
        val all = List(6) { s ->
            val origin = s * 30_000 - BLEED_MARGIN
            val reference = FloatArray(frames + 2 * BLEED_MARGIN) { strum(origin + it) }
            val part = { random.nextFloat() - 0.5f }
            Stretch(FloatArray(frames) { n -> 0.3f * reference[n + BLEED_MARGIN - 1_740] + 0.05f * part() }, reference)
        }
        assertEquals(-1_740, echoLag(all))
    }

    @Test
    fun aCopyFarLateIsFound() {
        // 150 ms late.
        assertEquals(-7_200, echoLag(stretches { n, r, _ -> 0.3f * r[n + BLEED_MARGIN - 7_200] }))
    }

    @Test
    fun aCopyEarlierThanTheClocksSayIsFound() {
        // Heard 30 ms before where the clocks put the backing.
        assertEquals(1_440, echoLag(stretches { n, r, _ -> 0.3f * r[n + BLEED_MARGIN + 1_440] }))
    }

    @Test
    fun aRunIsLookedAtNearTheWholeTakesLagFirst() {
        val all = stretches { n, r, _ -> 0.3f * r[n + BLEED_MARGIN - 1_760] }
        assertEquals(-1_760, echoLag(all, around = -1_740))
        // Far from it, a run has too little sound to look all over: it keeps the whole take's.
        assertNull(echoLag(all, around = -4_000))
    }

    @Test
    fun takesThatDisagreeKeepTheLikeliestLag() {
        // Like the backing in every stretch, but 6 ms later in every other one: the stronger of the two wins.
        val all = List(6) { s ->
            val random = Random(s)
            val reference = FloatArray(frames + 2 * BLEED_MARGIN) { random.nextFloat() - 0.5f }
            val (late, size) = if (s % 2 == 0) 1_740 to 0.3f else 2_028 to 0.2f
            Stretch(FloatArray(frames) { n -> size * reference[n + BLEED_MARGIN - late] }, reference)
        }
        assertEquals(-1_740, echoLag(all))
    }

    /** Over 20 dB less of the speaker's copy once it is worked out and taken back out. */
    private fun assertTakenOut(all: List<Stretch>) {
        val bleed = fitBleed(all, checkNotNull(echoLag(all)))
        val before = power(all.flatMap { it.voice.toList() })
        val after = power(
            all.flatMap { s -> s.voice.indices.map { s.voice[it] - bleed.at(s.reference, it, -BLEED_MARGIN) } },
        )
        assertTrue("$before -> $after", after < before / 10)
    }

    @Test
    fun withHeadphonesThereIsNothingToTakeOut() {
        assertNull(echoLag(stretches { _, _, random -> random.nextFloat() - 0.5f }))
    }

    @Test
    fun silenceHasNoCopy() {
        assertNull(echoLag(stretches { _, _, _ -> 0f }))
        // A song silent all through, under a short take sung over it.
        val random = Random(7)
        val voice = FloatArray(frames) { random.nextFloat() - 0.5f }
        assertNull(echoLag(listOf(Stretch(voice, FloatArray(frames + 2 * BLEED_MARGIN)))))
    }

    @Test
    fun aSilentSongTakesNothingFromTheVoice() {
        val random = Random(7)
        val reference = FloatArray(frames + 2 * BLEED_MARGIN)
        val voice = FloatArray(frames) { random.nextFloat() - 0.5f }
        val bleed = fitBleed(listOf(Stretch(voice, reference)), lag = 0)
        assertTrue(voice.indices.all { bleed.at(reference, it, -BLEED_MARGIN) == 0f })
    }
}
