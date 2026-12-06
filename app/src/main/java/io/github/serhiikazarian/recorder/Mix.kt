package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.tanh

/*
 * An overdub's mix, kept apart from Android so tests can run it. The voice is recorded alone, on the clean path, and
 * the backing is mixed in afterwards from its file, under the very moment of the voice it was heard with ([Anchor]):
 * each brought to its loudness, the backing a little under the voice, then the whole to a fixed loudness, its loudest
 * peaks rounded off rather than clipped ([Mixdown] does the files).
 */

/** The backing sits at four fifths of the voice's loudness: Serj's balance while recording (2.61). */
private const val BACKING_SHARE = 0.8f

/** Where the mix's loud level sits: -3 dBFS, as loud as the phone's own automatic level leaves speech. */
private const val MIX_LEVEL = 0.71f

/** Nothing is raised by more than this, 30 dB, so a take with nothing sung never turns its hiss into a roar. */
private const val MAX_GAIN = 31.6f

/** "Loud" is what all but the loudest thousandth of the samples stay under: a click or a knock never sets it. */
private const val LOUD_SHARE = 0.999

/** Above this the mix bends smoothly towards full scale, which it never reaches: peaks round off, never clip. */
private const val KNEE = 0.8f

/** Loudness is measured on every this-many-th piece of a sound: plenty for its level, and quick. */
internal const val MEASURE_EVERY = 8

/** Steps of [Loudness]'s count per unit of full scale, and the largest size it tells apart. */
private const val STEPS_PER_UNIT = 4_096
private const val LARGEST = 8

/** How loud a sound is: its samples counted by size ([add], -1..1 at full scale), from which [level] reads. */
internal class Loudness {
    private val counts = LongArray(STEPS_PER_UNIT * LARGEST)
    private var total = 0L

    fun add(sample: Float) {
        counts[(abs(sample) * STEPS_PER_UNIT).toInt().coerceAtMost(counts.size - 1)]++
        total++
    }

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

/** The gains of the voice and of the backing, whose [Loudness] levels are given: the backing a little under. */
internal fun partGains(voice: Float, backing: Float): Pair<Float, Float> =
    gainTo(voice, 1f) to gainTo(backing, BACKING_SHARE)

/** The gain that brings the mix, at loud [level] once the parts have theirs, to its fixed loudness. */
internal fun mixGain(level: Float): Float = gainTo(level, MIX_LEVEL)

/** [x] as it is up to [KNEE], then bent smoothly towards full scale, never past it. */
internal fun softClip(x: Float): Float {
    val size = abs(x)
    if (size <= KNEE) return x
    val room = 1f - KNEE
    return sign(x) * (KNEE + room * tanh((size - KNEE) / room))
}

/** A sample of the mix [x] at [gain], as 16 bits: rounded off near full scale ([softClip]), never clipped. */
internal fun mixSample(x: Float, gain: Float): Short = (softClip(x * gain) * Short.MAX_VALUE).roundToInt().toShort()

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
 * [anchors] that holds there.
 */
internal class BackingClock(anchors: List<Anchor>, private val voiceRate: Int, private val backingRate: Int) {
    private val anchors = listOf(TOGETHER) + anchors.sortedBy { it.from }

    fun at(frame: Long): Double {
        val anchor = anchors.last { it.from <= frame }
        return anchor.backingUs * backingRate / 1e6 + (frame - anchor.frame).toDouble() * backingRate / voiceRate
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
    /** How loud it is ([Loudness.level]), from every [MEASURE_EVERY]th sample. */
    fun level(): Float {
        val loudness = Loudness()
        for (i in 0 until (frames * channels).toInt() step MEASURE_EVERY) loudness.add(samples.get(i) / 32768f)
        return loudness.level()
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

/**
 * Mixes the voice, [voiceChannels] 16-bit samples a frame, with the [backing] where [clock] puts it, at [gains] (voice,
 * backing); [channels] out, the larger of the two, a mono part heard on both.
 */
internal class Mixer(
    private val voiceChannels: Int,
    private val backing: Backing?,
    private val clock: BackingClock,
    private val gains: Pair<Float, Float>,
) {
    val channels = maxOf(voiceChannels, backing?.channels ?: 1)

    /** Mixes [frames] frames of [voice], the voice's from frame [first] on, into [out], interleaved. */
    fun mix(voice: ShortBuffer, first: Long, frames: Int, out: FloatArray) {
        val (voiceGain, backingGain) = gains
        for (f in 0 until frames) {
            val at = clock.at(first + f)
            for (c in 0 until channels) {
                val sung = voice.get(f * voiceChannels + c.coerceAtMost(voiceChannels - 1)) / 32768f * voiceGain
                val played = backing?.sample(at, c) ?: 0f
                out[f * channels + c] = sung + played * backingGain
            }
        }
    }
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
