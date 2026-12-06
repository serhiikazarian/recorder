package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/*
 * An overdub's mix, kept apart from Android so tests can run it. The voice is recorded alone, on the clean path, and
 * the backing is mixed in afterwards from its file, under the very moment of the voice it was heard with ([Anchor]).
 * The backing stays as it was, sample for sample; what was played (a voice, a second guitar), the speaker's copy
 * taken out of it (Bleed.kt), is raised to sit over it by average loudness; then the whole goes back to the backing's
 * own loudness, only true overs rounded off. All of it is worked out from a share of the take ([mixGains]);
 * [Mixdown] does the files.
 */

/** The backing's average loudness against what was played over it: Serj's 0.8 (2.61), then 20% quieter (2.72). */
private const val BACKING_SHARE = 0.64f

/** Where a voice without a backing to follow is brought: -3 dBFS, as loud as the phone's own level leaves speech. */
private const val MIX_LEVEL = 0.71f

/** Nothing is raised by more than this, 30 dB, so a take with nothing played never turns its hiss into a roar. */
private const val MAX_GAIN = 31.6f

/** "Loud" is what all but the loudest thousandth of the samples stay under: a click or a knock never sets it. */
private const val LOUD_SHARE = 0.999

/**
 * Above this the mix bends smoothly towards full scale, which it never passes: only overs round off (2.68's 0.8 bent
 * the original's own peaks, part of what Serj heard as "a little harsh", 2.70).
 */
private const val KNEE = 0.95f

/** Steps of [Loudness]'s count per unit of full scale, and the largest size it tells apart. */
private const val STEPS_PER_UNIT = 4_096
private const val LARGEST = 8

/** How loud a sound is: its samples counted by size ([add], -1..1 at full scale), from which [level] and [rms] read. */
internal class Loudness {
    private val counts = LongArray(STEPS_PER_UNIT * LARGEST)
    private var total = 0L
    private var power = 0.0

    fun add(sample: Float) {
        counts[(abs(sample) * STEPS_PER_UNIT).toInt().coerceAtMost(counts.size - 1)]++
        total++
        power += sample * sample
    }

    /** Its average loudness, as the ear takes it more than its peaks; 0 for nothing at all. */
    fun rms(): Float = if (total == 0L) 0f else sqrt(power / total).toFloat()

    /** How loud its loud parts are: what all but its loudest thousandth stay under; 0 for nothing at all. */
    fun level(): Float {
        var left = ((1 - LOUD_SHARE) * total).toLong()
        for (step in counts.indices.reversed()) {
            left -= counts[step]
            if (left < 0) return (step + 1f) / STEPS_PER_UNIT
        }
        return 0f
    }
}

/** The gain that brings a loud [level] to [to], never more than [MAX_GAIN]. */
internal fun gainTo(level: Float, to: Float): Float = if (level * MAX_GAIN <= to) MAX_GAIN else to / level

/**
 * The voice's gain, on average as loud as [voice]: up to where the backing, on average as loud as [backing], sits at
 * [BACKING_SHARE] of it. Silent, or no backing to follow, as it is (the mix's gain sees to that).
 */
internal fun voiceGain(voice: Float, backing: Float): Float =
    if (voice <= 0f || backing <= 0f) 1f else gainTo(voice, backing / BACKING_SHARE)

/** The gain that brings the mix, at loud [mix], back to the backing's loudness [backing]; without one, to -3 dBFS. */
internal fun mixGain(mix: Float, backing: Float): Float = gainTo(mix, if (backing > 0f) backing else MIX_LEVEL)

/** [x] as it is up to [KNEE], then bent smoothly towards full scale, never past it. */
internal fun softClip(x: Float): Float {
    val size = abs(x)
    if (size <= KNEE) return x
    val room = 1f - KNEE
    return sign(x) * (KNEE + room * tanh((size - KNEE) / room))
}

/** A sample of the mix [x] at [gain], as 16 bits: rounded off near full scale ([softClip]), never clipped. */
internal fun mixSample(x: Float, gain: Float): Short =
    (softClip(x * gain) * 32768f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

/**
 * The voice's frame [frame] was heard as the backing played [backingUs]; this holds from the voice's frame [from] on,
 * until the next anchor's (each pause and resume starts one). A time before the backing's start or past its end is
 * silence there.
 */
internal data class Anchor(val from: Long, val frame: Long, val backingUs: Long)

/** Until the clocks tell better: the voice and the backing start together, as they are started. */
private val TOGETHER = Anchor(0, 0, 0)

/**
 * Where in the backing, in its frames at [backingRate], each frame of the voice, at [voiceRate], falls: by the latest
 * [anchors] that holds there. At the same rate, on whole frames, so the backing is read exactly as it was.
 */
internal class BackingClock(anchors: List<Anchor>, private val voiceRate: Int, private val backingRate: Int) {
    private val anchors = listOf(TOGETHER) + anchors.sortedBy { it.from }

    fun at(frame: Long): Double {
        // Before the voice's start (the speaker's copy looks a little back), as at its start.
        val anchor = anchors.last { it.from <= frame.coerceAtLeast(0) }
        val at = anchor.backingUs * backingRate / 1e6 + (frame - anchor.frame).toDouble() * backingRate / voiceRate
        return if (voiceRate == backingRate) round(at) else at
    }
}

/** The backing's sound, decoded: [frames] frames of [channels] 16-bit samples at [rate]; over and over with [loop]. */
internal class Backing(
    private val samples: ShortBuffer,
    val channels: Int,
    val rate: Int,
    private val frames: Long,
    private val loop: Boolean,
) {
    /**
     * Its channels as one, under the voice's frames from [first] - [BLEED_MARGIN] to [first] + [frames] +
     * [BLEED_MARGIN] by [clock]: what the speaker played there ([Bleed]).
     */
    fun reference(clock: BackingClock, first: Long, frames: Int) = FloatArray(frames + 2 * BLEED_MARGIN) { m ->
        val at = clock.at(first + m - BLEED_MARGIN)
        var sum = 0f
        for (c in 0 until channels) sum += sample(at, c)
        sum / channels
    }

    /** Its [channel] at frame [at], between two frames by straight line; 0 outside it, -1..1. */
    fun sample(at: Double, channel: Int): Float {
        val place = if (loop && frames > 0) at.mod(frames.toDouble()) else at
        val first = floor(place).toLong()
        if (first < 0 || first >= frames) return 0f
        val c = channel.coerceAtMost(channels - 1)
        val a = samples.get((first * channels + c).toInt())
        val next = when {
            first + 1 < frames -> first + 1
            loop -> 0
            else -> first
        }
        val b = samples.get((next * channels + c).toInt())
        return (a + (b - a) * (place - first).toFloat()) / 32768f
    }
}

/** A chunk of the voice read ahead: [frames] frames of interleaved [samples], the voice's from frame [first] on. */
internal class Chunk(val first: Long, val frames: Int, val samples: ShortBuffer)

/**
 * Mixes the voice, [voiceChannels] 16-bit samples a frame, each channel without its speaker's copy ([bleeds]), with
 * the [backing] where [clock] puts it, at [gains] (voice, backing); [channels] out, the larger of the two, a mono part
 * heard on both.
 */
internal class Mixer(
    private val voiceChannels: Int,
    private val backing: Backing?,
    private val clock: BackingClock,
    private val gains: Pair<Float, Float>,
    private val bleeds: List<Bleed?> = emptyList(),
) {
    val channels = maxOf(voiceChannels, backing?.channels ?: 1)
    private val voice = FloatArray(voiceChannels)

    /** Mixes [chunk] into [out], interleaved. */
    fun mix(chunk: Chunk, out: FloatArray) {
        val (voiceGain, backingGain) = gains
        val reference = reference(chunk)
        for (f in 0 until chunk.frames) {
            for (v in 0 until voiceChannels) voice[v] = voiceAt(chunk, reference, f, v) * voiceGain
            val at = clock.at(chunk.first + f)
            for (c in 0 until channels) {
                val played = backing?.sample(at, c) ?: 0f
                out[f * channels + c] = voice[c.coerceAtMost(voiceChannels - 1)] + played * backingGain
            }
        }
    }

    /** What the backing played under [chunk], for its speaker's copy; null without one to take out. */
    private fun reference(chunk: Chunk) =
        if (bleeds.any { it != null }) backing?.reference(clock, chunk.first, chunk.frames) else null

    /** The voice's channel [v] at frame [f] of [chunk], -1..1, its speaker's copy taken out. */
    private fun voiceAt(chunk: Chunk, reference: FloatArray?, f: Int, v: Int): Float =
        chunk.samples.get(f * voiceChannels + v) / 32768f - (reference?.let { bleeds[v]?.at(it, f) } ?: 0f)
}

/**
 * The voice's gain and the whole mix's, from [chunks] spread over the take: the voice set over the backing by their
 * average loudness ([voiceGain]), then the mix brought back to the backing's loudness ([mixGain]).
 */
internal fun mixGains(
    chunks: List<Chunk>,
    voiceChannels: Int,
    backing: Backing?,
    clock: BackingClock,
    bleeds: List<Bleed?>,
): Pair<Float, Float> {
    val voice = Loudness()
    val played = Loudness()
    val backingAlone = Mixer(voiceChannels, backing, clock, 0f to 1f)
    val voiceAlone = Mixer(voiceChannels, backing, clock, 1f to 0f, bleeds)
    for (chunk in chunks) {
        voiceAlone.each(chunk) { voice.add(it) }
        backingAlone.each(chunk) { played.add(it) }
    }
    val voiceGain = voiceGain(voice.rms(), played.rms())
    val mixed = Loudness()
    val mixer = Mixer(voiceChannels, backing, clock, voiceGain to 1f, bleeds)
    for (chunk in chunks) mixer.each(chunk) { mixed.add(it) }
    return voiceGain to mixGain(mixed.level(), played.level())
}

/** At most [most] of these, spread evenly from the first. */
internal fun <T> List<T>.spread(most: Int): List<T> = filterIndexed { i, _ -> i % ((size + most - 1) / most) == 0 }

/** Hands [use] every sample this mixer makes of [chunk]. */
private inline fun Mixer.each(chunk: Chunk, use: (Float) -> Unit) {
    val out = FloatArray(chunk.frames * channels)
    mix(chunk, out)
    out.forEach(use)
}

/**
 * What an overdub's mix needs, noted beside its voice ([Takes.mixFile]) from the start, so a take cut off by a kill is
 * mixed too: the [backing] recording, whether it [loop]s, whether the result is a [wav], and the [anchors] as they
 * come.
 */
internal data class MixNote(
    val backing: String,
    val loop: Boolean,
    val wav: Boolean,
    val anchors: List<Anchor> = emptyList(),
) {
    /** The note's first lines; each anchor follows on a line of its own ([anchorLine]). */
    fun head() = "$backing\n$loop\n$wav\n"

    companion object {
        fun anchorLine(anchor: Anchor) = "${anchor.from} ${anchor.frame} ${anchor.backingUs}\n"

        /** Null for no note. Only whole lines count: one a kill cut short is left out. */
        fun decode(text: String): MixNote? {
            val lines = text.split('\n').dropLast(1)
            if (lines.size < 3) return null
            val anchors = lines.drop(3).mapNotNull { line ->
                val numbers = line.split(' ').mapNotNull(String::toLongOrNull)
                if (numbers.size == 3) Anchor(numbers[0], numbers[1], numbers[2]) else null
            }
            return MixNote(lines[0], lines[1].toBoolean(), lines[2].toBoolean(), anchors)
        }
    }
}
