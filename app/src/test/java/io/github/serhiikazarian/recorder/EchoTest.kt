package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The room's echo of the song in an instrument part, taken out once the speaker's own copy is ([Bleed]). */
class EchoTest {
    private val frames = 4_096
    private val span = frames + 2 * ECHO_MARGIN

    /** A song as the speaker played it from frame [from] on: noise, and with [note] the guitar's note held. */
    private fun song(random: Random, from: Int, size: Int, note: Boolean = false) = FloatArray(size) {
        val held = if (note) 0.3 * sin(2 * PI * 196.0 * (from + it) / 48_000 + 1) else 0.0
        (random.nextFloat() - 0.5f) * 0.2f + held.toFloat()
    }

    /** The room's echo of [song] under frame [n] of the voice: soon after, then rings 10 and 80 ms on. */
    private fun echo(song: FloatArray, n: Int): Float {
        val at = n + ECHO_REACH
        return 0.3f * song[at - 30] + 0.2f * song[at - 500] + 0.1f * song[at - 3_800]
    }

    /** A guitar's note, a few cents off the song's, plucked every half second: frame [n] of a stretch from [from]. */
    private fun guitar(from: Int, n: Int): Float {
        val at = from + n
        return (0.05 * sin(2 * PI * 196.4 * at / 48_000 + from * 0.37) * exp(-at.mod(24_000) / 9_600.0)).toFloat()
    }

    private fun stretch(
        random: Random,
        from: Int,
        size: Int = span,
        note: Boolean = false,
    ): Pair<EchoStretch, FloatArray> {
        val reference = song(random, from - ECHO_REACH, size + ECHO_REACH, note)
        val voice = FloatArray(size) { echo(reference, it) + guitar(from, it) }
        return EchoStretch(listOf(voice), reference) to reference
    }

    private fun power(x: (Int) -> Float) = (ECHO_MARGIN until ECHO_MARGIN + frames).sumOf { x(it).toDouble() * x(it) }

    private fun db(ratio: Double) = 10 * log10(ratio)

    /** Over a song, its echo louder than the guitar: how far, in dB, the echo comes down, and the guitar. */
    private fun cleaned(note: Boolean, share: Float = 1f): Pair<Double, Double> {
        val random = Random(7)
        val echo = fitEcho(List(64) { stretch(random, it * 30_000, note = note).first }, share)
        val (heard, reference) = stretch(random, 7_000, note = note)
        val out = echo.clean(heard).single()
        val echoed = power { echo(reference, it) }
        assertTrue(echoed > power { guitar(7_000, it) })
        return db(power { out[it] - guitar(7_000, it) } / echoed) to db(power { out[it] } / power { guitar(7_000, it) })
    }

    @Test
    fun theRoomsEchoIsTakenOutAndTheGuitarKept() {
        val (echo, guitar) = cleaned(note = false)
        assertTrue(echo < -15.0)
        assertEquals(0.0, guitar, 2.0)
    }

    @Test
    fun aHalfPlayedPartLosesHalfTheEcho() {
        // Half the echo's sound taken out: 6 dB down.
        assertEquals(-6.0, cleaned(note = false, share = 0.5f).first, 2.0)
    }

    @Test
    fun aGuitarPlayingTheSongsNoteIsKeptAndHalfThatNotesEchoStays() {
        // Half the note's echo taken out where both play it (6 dB), the rest of the song's echo all: some 8 dB in all.
        val (echo, guitar) = cleaned(note = true)
        assertEquals(-8.0, echo, 2.0)
        assertTrue(guitar > -2.0)
    }

    @Test
    fun aNoteFadingOutCountsLessAndLessNeverFlipping() {
        // A note at one pitch over an even floor, fading 1 dB a step: how clearly it is a note moves in small steps.
        val weights = (0..20).map { step ->
            val power = FloatArray(513) { 1f }
            power[100] = 10f * 10f.pow(-step / 10f)
            notes(power)[100]
        }
        assertEquals(1f, weights.first(), 0f)
        assertEquals(0f, weights.last(), 0f)
        for (i in 1 until weights.size) assertTrue(weights[i] <= weights[i - 1] && weights[i - 1] - weights[i] < 0.3f)
    }

    @Test
    fun aVoiceOverSilenceIsLeftAsItIs() {
        val random = Random(3)
        val echo = fitEcho(List(4) { stretch(random, it * 30_000).first })
        val voice = FloatArray(span) { guitar(0, it) + (random.nextFloat() - 0.5f) * 0.01f }
        val out = echo.clean(EchoStretch(listOf(voice), FloatArray(span + ECHO_REACH))).single()
        for (n in ECHO_MARGIN until ECHO_MARGIN + frames) assertEquals(voice[n], out[n], 1e-5f)
    }

    @Test
    fun chunkByChunkItIsTheSameAsWhole() {
        // Each chunk cleaned on its own, as on the phone's cores, joins up with the next without a seam.
        val random = Random(5)
        val echo = fitEcho(List(4) { stretch(random, it * 30_000).first })
        val (whole, reference) = stretch(random, 0, 3 * frames + 2 * ECHO_MARGIN)
        val all = echo.clean(whole).single()
        for (c in 0 until 3) {
            val voice = whole.voices.single().copyOfRange(c * frames, c * frames + span)
            val part = reference.copyOfRange(c * frames, c * frames + span + ECHO_REACH)
            val out = echo.clean(EchoStretch(listOf(voice), part)).single()
            for (n in ECHO_MARGIN until ECHO_MARGIN + frames) {
                assertTrue(abs(all[c * frames + n] - out[n]) < 1e-5f)
            }
        }
    }

    @Test
    fun songWindowsKeptFromOtherChunksCleanExactlyAsWorkedOutAfresh() {
        // Chunks in the order a phone's cores may take them, a short one too (the take's last); its song made up.
        val song = { from: Long, size: Int -> FloatArray(size) { sin((from + it) * 0.013).toFloat() * (from + it) } }
        val random = Random(9)
        val echo = fitEcho(List(4) { stretch(random, it * 30_000).first })
        var asked = 0
        val kept = SongWindows()
        val chunks = listOf(0 to frames, 1 to frames, 2 to frames, 4 to frames, 3 to frames, 5 to 1_000, 4 to frames) +
            listOf(5 to 1_000, 5 to 1_000, 5 to frames, 5 to 1_000)
        for ((c, length) in chunks) {
            val from = c.toLong() * frames - ECHO_MARGIN - ECHO_REACH
            val size = length + 2 * ECHO_MARGIN + ECHO_REACH
            val voice = FloatArray(size - ECHO_REACH) { random.nextFloat() - 0.5f }
            val songs = kept.of(from, size) { at, n -> song(at, n).also { asked += n } }
            val afresh = echo.clean(EchoStretch(listOf(voice), song(from, size))).single()
            assertArrayEquals(afresh, echo.clean(listOf(voice), songs).single(), 0f)
        }
        // Most of each chunk's song was kept from the one before.
        assertTrue(asked < chunks.size * (frames + 2 * ECHO_MARGIN + ECHO_REACH) / 2)
    }
}
