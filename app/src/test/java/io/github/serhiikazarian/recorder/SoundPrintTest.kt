package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test

private const val RATE = 48_000
private const val CHUNK = 4_096

/** The voice: 2.5 s, so its last chunk is a short one. */
private const val VOICE_FRAMES = 120_000

/** The backing: longer than the voice, as it is under a take. */
private const val BACKING_FRAMES = 144_000

/** Where the volume buttons were pressed, in the voice's frames. */
private const val PRESS = 72_000

/** How late the speaker's copy reaches the voice, and its room echo, in frames. */
private const val COPY_LATE = 480
private const val ECHO_LATE = 2_400

/** A part YAMNet hears as half played; and a played and a sung one, so a change to one leaves the other be. */
private const val PLAYED = 0.5f

/**
 * The overdub mix and Music mode's raise, run on a made-up take, pinned to the last sample (CLAUDE.md: "refactors
 * must not change a sample"). Integers only make the take, so it is the same on every run. A failure here means
 * the sound changed: a refactor must not; a change Serj approved puts the new print in [PRINT].
 */
class SoundPrintTest {
    @Test
    fun refactorsLeaveTheOverdubAndMusicSoundSampleForSample() {
        assertEquals("The sound changed. Meant (Serj approved it)? Put the new print in PRINT.", PRINT, print())
    }

    private fun print(): String {
        val noise = Noise()
        val song = ShortArray(2 * BACKING_FRAMES) { i ->
            val n = i / 2
            ((if (i % 2 == 0) triangle(n, 109, 8_000) else triangle(n, 164, 6_000)) + noise.next() / 4).toShort()
        }
        val backing = Backing(ShortBuffer.wrap(song), 2, RATE, BACKING_FRAMES.toLong(), loop = false)
        val heard = { n: Int -> if (n < 0) 0 else (song[2 * n] + song[2 * n + 1]) / 2 }
        val voice = ShortArray(VOICE_FRAMES) { n ->
            val louder = if (n >= PRESS) 141 else 100
            val copy = (30 * heard(n - COPY_LATE) + 10 * heard(n - ECHO_LATE)) * louder / 10_000
            // Phrases with a pause after each two, and a knock in each: its peaks reach the soft ceiling.
            val part = when {
                n / 12_000 % 3 == 2 -> 0
                n % 12_000 in 500 until 740 -> 20_000
                else -> triangle(n, 73, 3_000)
            }
            (copy + part + noise.next() / 8).toShort()
        }
        val chunks = (0 until VOICE_FRAMES step CHUNK).map { chunk(voice, it) }
        val told = BackingClock(emptyList(), RATE, RATE, listOf(Volume(0, -12f), Volume(PRESS.toLong(), -9f)))
        val stretch = { chunk: Chunk, clock: BackingClock ->
            val reference = backing.reference(clock, chunk.first - BLEED_MARGIN, chunk.frames + 2 * BLEED_MARGIN)
            Stretch(FloatArray(chunk.frames) { chunk.samples.get(it) / 32768f }, reference)
        }
        val lag = echoLag(chunks.spread(4).map { stretch(it, told) }) ?: 0
        val clock = told.heard(told.runs.map { lag })
        val bleed = fitBleed(chunks.spread(12).map { stretch(it, clock) }, lag = 0)
        val part = Mixer(1, backing, clock, 1f to 0f, listOf(bleed))
        val sung = sung(listOf(mixed(part, chunks.take(8)).map { it / 32768f }.toFloatArray()), RATE)
        val overdub = { played: Float ->
            val cleaned = part.withEcho(chunks, played)
            val lead = Lead(played = played, presence = 0.9f, songPlayed = 0.5f, nudge = 1f)
            mixed(cleaned.at(balance(chunks, cleaned, lead)), chunks)
        }
        val peaks = chunks.map { c -> (0 until c.frames).maxOf { abs(c.samples.get(it).toInt()) } / 32768f }
        val gain = raise(peaks.toFloatArray())
        val music = ShortArray(VOICE_FRAMES) { mixSample(voice[it] / 32768f * gain) }
        return "overdub ${crc(overdub(PLAYED))}, played ${crc(overdub(1f))}, sung part ${crc(overdub(0f))}, " +
            "music ${crc(music)}, sung $sung"
    }

    /** The chunk of [voice] from [first], read as Mixdown reads it: [ECHO_MARGIN] more each end, silent past it. */
    private fun chunk(voice: ShortArray, first: Int): Chunk {
        val frames = minOf(CHUNK, VOICE_FRAMES - first)
        val around = ShortArray(frames + 2 * ECHO_MARGIN) { voice.getOrElse(first - ECHO_MARGIN + it) { 0 } }
        val samples = ShortBuffer.wrap(around, ECHO_MARGIN, frames).slice()
        return Chunk(first.toLong(), frames, samples, ShortBuffer.wrap(around))
    }

    /** [chunks] as [mixer] writes them out, one after another. */
    private fun mixed(mixer: Mixer, chunks: List<Chunk>): ShortArray = chunks.flatMap { chunk ->
        val out = FloatArray(chunk.frames * mixer.channels).also { mixer.mix(chunk, it) }
        out.map(::mixSample)
    }.toShortArray()

    private fun crc(samples: ShortArray) = CRC32().run {
        for (s in samples) {
            update(s.toInt() and 0xff)
            update(s.toInt() shr 8 and 0xff)
        }
        "%08x".format(value)
    }

    private fun triangle(n: Int, period: Int, size: Int) = (4 * size * (n % period) / period).let {
        if (it < 2 * size) it - size else 3 * size - it
    }

    /** The same noise each run: a plain linear congruential generator, -1,000..1,000. */
    private class Noise {
        private var state = 12_345

        fun next(): Int {
            state = state * 1_103_515_245 + 12_345
            return (state ushr 16) % 2_001 - 1_000
        }
    }

    private companion object {
        const val PRINT = "overdub 3d56ad62, played ed5e4c9d, sung part 98bbd234, music 2146054b, sung false"
    }
}
