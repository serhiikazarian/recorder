package io.github.serhiikazarian.recorder

import java.nio.ShortBuffer
import java.util.stream.Collectors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/*
 * An overdub's mix, kept apart from Android so tests can run it. The voice is recorded alone, on the clean path, and
 * the backing is mixed in afterwards from its file, under the very moment of the voice it was heard with ([Anchor]).
 * The backing stays as it was, sample for sample, only louder or quieter; what was played (a voice, a second guitar),
 * the speaker's copy taken out of it (Bleed.kt; an instrument's room echo too, Echo.kt), is brought to a normal
 * take's loudness, the backing under it at Serj's balance, and only true overs are rounded off. Both gains are worked
 * out from a share of the take ([balance]); [Mixdown] does the files.
 */

/**
 * Where the phone's own level leaves a normal take, on average, -14 dBFS: an overdub's part and backing together come
 * out there, the part on top at Serj's balance (2.84: "sum of parts to have normal track's loudness").
 */
internal const val NORMAL_TAKE = 0.2f

/** An overdub comes out under a normal take, -4 dB, short of clipping (Serj: "minus 3-5 db"). */
internal const val OVERDUB_TRIM = 0.631f

/**
 * What was played over the backing against the backing, in the part's own pitches ([standsOver]; amplitude, 18 dB):
 * Serj's balance by ear, 1:5 measured over all pitches until 4.61.
 */
internal const val PART_OVER_BACKING = 8f

/**
 * Where a song has next to nothing, it still covers this share of its power (-30 dB): the ear smears a sound over the
 * pitches beside it, and an empty band must not make a part seem to stand out without end.
 */
private const val BAND_FLOOR = 1e-3

/**
 * A part not sung (an instrument) stands this much further over the backing, in dB, the backing coming down so
 * nothing clips (Serj, 4.79: "Instrument+5"; 4.85: "drastically shift the ratio in favor of the new part")...
 */
internal const val PLAYED_OVER_DB = 15f

/**
 * ...and a sung one ([Hearing.played], else [sung]) comes down this much, nothing else touched (4.71: 3 dB,
 * 4.79: "vocal -3")...
 */
private const val SUNG_DOWN_DB = 6f

/**
 * ...and by up to this more when it also sits in the song's gaps (Serj, after a flat 5 dB in 4.69: "4.68 sounded
 * better ... keep that gap rule with stronger lowering of vocals")...
 */
private const val SUNG_GAPS_DB = 5f

/** ...from when it stands this much further out in its own pitches than over all ([standsOver] against loudness)... */
private const val GAPS_FROM_DB = 3f

/** ...all of it from this much. A guitar over guitars stays at 0 to 2 dB, a voice over them 5 to 12. */
private const val GAPS_FULL_DB = 9f

/** Nothing is raised by more than this, 30 dB, so a take with nothing played never turns its hiss into a roar. */
private const val MAX_GAIN = 31.6f

/**
 * The part's loudness is measured where it sounds: in chunks within this much power of its loud ones, 30 dB. Quieter
 * chunks are its pauses, which would make a sparse part seem quiet and be raised too far.
 */
private const val SOUNDING_POWER = 1e-3

/** Its loud chunks: this far up its chunks, quietest first. */
private const val LOUD_CHUNK = 0.9

/**
 * The voice falls silent at the take's start and around each press of the volume buttons, from this long (s)
 * before to... what the phone makes itself there, right beside the microphone (a recording stopped for the overdub
 * still sounding for a moment, Serj 2.81: "short clipping sound"; a button's knock, 2.77), the voice's gain would
 * raise.
 */
private const val HUSH_BEFORE = 0.1f

/** ...this long after it, fading out and in over... */
private const val HUSH_AFTER = 0.25f

/** ...this long. */
private const val HUSH_FADE = 0.02f

/**
 * Above this the mix bends smoothly towards full scale, which it never passes: only overs round off (2.68's 0.8 bent
 * the original's own peaks, part of what Serj heard as "a little harsh", 2.70).
 */
private const val KNEE = 0.95f

/** A Music mode take's loudest moment, bar a few ([IGNORED_CHUNKS]), is raised to this, -1 dBFS, under [KNEE]. */
private const val MUSIC_PEAK = 0.89f

/**
 * The raise passes over a take's loudest chunks (~85 ms each), at least this many, so one knock or lone pluck can't
 * hold it back (Serj, 2.93); what they hold over [MUSIC_PEAK] is rounded off ([softClip])...
 */
private const val IGNORED_CHUNKS = 2

/** ...and 1 in this many in a long take, never more than half of a short one. */
private const val IGNORED_SHARE = 1_000

/** How far a Music mode take written ahead may be from the level its whole asks, in dB (Serj, after 4.01). */
private const val LEVEL_SLACK_DB = 0.5f

/** Where the part comes out, on average: with the backing [PART_OVER_BACKING] under it, at [NORMAL_TAKE] less trim. */
private val PART = NORMAL_TAKE * OVERDUB_TRIM / hypot(1f, 1f / PART_OVER_BACKING)

/** The gain that brings [level] to [to], never more than [MAX_GAIN]. */
internal fun gainTo(level: Float, to: Float): Float = if (level * MAX_GAIN <= to) MAX_GAIN else to / level

/**
 * The gains of the voice and the backing, on average as loud as [voice] and [backing]: the two together (as unrelated
 * sounds add) at [NORMAL_TAKE], under it ([OVERDUB_TRIM]), and the backing [PART_OVER_BACKING] under the voice
 * as it comes out. A part too quiet to raise all the way ([MAX_GAIN]) takes the backing down with it, so it stays on
 * top (Serj, 4.54: "Отталкиваться надо от громкости нового трека"); a take with nothing in it keeps the backing.
 * The backing is never raised, only lowered (Serj, 4.55: "It should not get a boost"): over a quiet backing the part
 * comes down to its balance instead (Serj, 4.60: "the voice is still too loud").
 */
internal fun gains(voice: Float, backing: Float): Pair<Float, Float> {
    val voiceGain = gainTo(voice, PART)
    val heard = if (voice > 0f) voice * voiceGain else PART
    val backingGain = gainTo(backing, heard / PART_OVER_BACKING)
    if (backingGain <= 1f || voice == 0f || backing == 0f) return voiceGain to backingGain.coerceAtMost(1f)
    return backing * PART_OVER_BACKING / voice to 1f
}

/**
 * How far, in dB, a part whose power in each octave band is [part] stands over a backing with [backing] there: each
 * band's difference, counted by the part's share in it ([Heard]). A voice over a guitar song sings where the guitars
 * leave room and stands out more than its power says; a guitar over guitars plays right on them (Serj, 4.60: "the
 * voice is still too loud and acoustic guitar is too quiet"). Endless over a silent backing.
 */
internal fun standsOver(part: DoubleArray, backing: DoubleArray): Float {
    val floor = backing.sum() * BAND_FLOOR
    if (floor == 0.0) return Float.POSITIVE_INFINITY
    val whole = part.sum()
    val bands = part.indices.filter { part[it] > 0 }
    return bands.sumOf { part[it] / whole * 10 * log10(part[it] / maxOf(backing[it], floor)) }.toFloat()
}

/**
 * The one gain a Music mode take is raised by, from each chunk's loudest sample [chunkPeaks] (0..1): its loudest
 * moment, bar the few loudest chunks ([IGNORED_CHUNKS]), to [MUSIC_PEAK], all else by the same. Never lowered; at
 * most [MAX_GAIN].
 */
internal fun raise(chunkPeaks: FloatArray): Float {
    val loudest = chunkPeaks.sortedArrayDescending()
    val ignored = maxOf(IGNORED_CHUNKS, loudest.size / IGNORED_SHARE).coerceAtMost(loudest.size / 2)
    return gainTo(loudest.getOrElse(ignored) { 0f }, MUSIC_PEAK).coerceAtLeast(1f)
}

/**
 * Whether a Music mode take raised by [used], written ahead while it recorded ([SaveAhead]), is close enough to the
 * [asked] gain ([raise]) of its whole to keep: within [LEVEL_SLACK_DB].
 */
internal fun levelsAgree(used: Float, asked: Float): Boolean = abs(20 * log10(used / asked)) <= LEVEL_SLACK_DB

/** [x] as it is up to [KNEE], then bent smoothly towards full scale, never past it. */
internal fun softClip(x: Float): Float {
    val size = abs(x)
    if (size <= KNEE) return x
    val room = 1f - KNEE
    return sign(x) * (KNEE + room * tanh((size - KNEE) / room))
}

/** A sample of the mix [x], as 16 bits: rounded off near full scale ([softClip]), never clipped. */
internal fun mixSample(x: Float): Short =
    (softClip(x) * 32768f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

/**
 * The voice's frame [frame] was heard as the backing played [backingUs]; this holds from the voice's frame [from] on,
 * until the next anchor's (each pause and resume starts one). A time before the backing's start or past its end is
 * silence there.
 */
internal data class Anchor(val from: Long, val frame: Long, val backingUs: Long)

/**
 * From the voice's frame [from] on, the speaker played the backing at [db], as Android rates its volume: the copy in
 * the voice follows the volume buttons (Serj, 2.77: changing it "causes audio artefacts").
 */
internal data class Volume(val from: Long, val db: Float)

/** Until the clocks tell better: the voice and the backing start together, as they are started. */
private val TOGETHER = Anchor(0, 0, 0)

/**
 * Where in the backing, in its frames at [backingRate], each frame of the voice, at [voiceRate], falls: by the latest
 * [anchors] that holds there. At the same rate, on whole frames, so the backing is read exactly as it was. And how
 * loud the speaker played it there, by the latest of [volumes].
 */
internal class BackingClock(
    anchors: List<Anchor>,
    val voiceRate: Int,
    private val backingRate: Int,
    private val told: List<Volume> = emptyList(),
) {
    // Arrays, worked out once: asked every frame of the mix, they must not allocate or recount.
    private val anchors = (listOf(TOGETHER) + anchors.sortedBy { it.from }).toTypedArray()
    private val volumes = told.sortedBy { it.from }.toTypedArray()

    /** Where each run of the voice under one anchor starts, in its frames: the take's start, each pause's end. */
    val runs get() = anchors.map { it.from }.distinct()

    /**
     * This clock with the backing under each of [runs] moved to where the voice heard it: [lags] frames later or
     * (positive) earlier, as the speaker's copy in it says ([echoLag]).
     */
    fun heard(lags: List<Int>): BackingClock {
        val runs = runs
        val moved = anchors.map { a -> Anchor(a.from, a.frame - lags[runs.indexOf(a.from)], a.backingUs) }
        return BackingClock(moved, voiceRate, backingRate, told)
    }

    /** How loud the speaker played from each of [volumes] on, against how it started. */
    private val loudness = FloatArray(this.volumes.size) { 10f.pow((this.volumes[it].db - this.volumes[0].db) / 20) }

    /** The take's start, and every volume after the first: a press. */
    private val hushes = longArrayOf(0L) + this.volumes.drop(1).map { it.from }

    /** How loud the speaker played under the voice's [frame], against how it started: 1 untold. */
    fun speaker(frame: Long): Float = loudness.getOrElse(volumes.indexOfLast { it.from <= frame }) { 1f }

    /** How much of the voice is kept at its [frame]: none at the start and around a press of the volume buttons. */
    fun kept(frame: Long): Float {
        var kept = 1f
        for (hush in hushes) {
            val t = (frame - hush).toFloat() / voiceRate
            val inside = minOf(t + HUSH_BEFORE, HUSH_AFTER - t)
            if (inside > 0) kept = minOf(kept, 1 - (inside / HUSH_FADE).coerceAtMost(1f))
        }
        return kept
    }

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
    /** Its channels as one, under [frames] of the voice's from [from] by [clock]: what the speaker played ([Bleed]). */
    fun reference(clock: BackingClock, from: Long, frames: Int) = FloatArray(frames) { m ->
        val at = clock.at(from + m)
        var sum = 0f
        for (c in 0 until channels) sum += sample(at, c)
        sum / channels * clock.speaker(from + m)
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
 * A chunk of the voice read ahead: [frames] frames of interleaved [samples], the voice's from frame [first] on; and
 * [around], the same with [ECHO_MARGIN] more each end, silence past the voice's own ends ([Echo]).
 */
internal class Chunk(val first: Long, val frames: Int, val samples: ShortBuffer, val around: ShortBuffer = samples)

/**
 * Mixes the voice, [voiceChannels] 16-bit samples a frame, each channel without its speaker's copy ([bleeds]) and, for
 * an instrument, its room's [echo], with the [backing] where [clock] puts it, at [gains] (voice, backing); [channels]
 * out, the larger of the two, a mono part heard on both.
 */
internal class Mixer(
    private val voiceChannels: Int,
    private val backing: Backing?,
    private val clock: BackingClock,
    private val gains: Pair<Float, Float>,
    private val bleeds: List<Bleed> = emptyList(),
    private val echo: Echo? = null,
) {
    val channels = maxOf(voiceChannels, backing?.channels ?: 1)

    /** The voice's rate: frames a second. */
    val rate get() = clock.voiceRate

    /** The backing alone, as it is mixed in: no voice, so no copy to take out of it. Null without one. */
    val backingAlone get() = backing?.let { Mixer(voiceChannels, it, clock, 0f to 1f) }

    /** This mix at [gains] (voice, backing) instead. */
    fun at(gains: Pair<Float, Float>) = Mixer(voiceChannels, backing, clock, gains, bleeds, echo)

    /** This mix with the room's echo ([Echo]) worked out from [chunks] (read with [Chunk.around]) and taken out too. */
    fun withEcho(chunks: List<Chunk>): Mixer {
        val backing = backing ?: return this
        val echo = fitEcho(chunks.onCores { EchoStretch(voices(it, ECHO_MARGIN), backing.song(it)) })
        return Mixer(voiceChannels, backing, clock, gains, bleeds, echo)
    }

    /** The backing the speaker's copies reach under a chunk, against its first frame: from here... */
    private val copyFrom = bleeds.minOfOrNull { it.start } ?: 0

    /** ...to just before this many frames past its last. */
    private val copyPast = bleeds.maxOfOrNull { it.end } ?: 0

    /** Mixes [chunk] into [out], interleaved. Keeps nothing, so chunks mix on several cores at once ([onCores]). */
    fun mix(chunk: Chunk, out: FloatArray) {
        val (voiceGain, backingGain) = gains
        val voices = voices(chunk)
        val voice = FloatArray(voiceChannels)
        for (f in 0 until chunk.frames) {
            val gain = voiceGain * clock.kept(chunk.first + f)
            for (v in 0 until voiceChannels) voice[v] = voices[v][f] * gain
            val at = clock.at(chunk.first + f)
            for (c in 0 until channels) {
                val played = backing?.sample(at, c) ?: 0f
                out[f * channels + c] = voice[c.coerceAtMost(voiceChannels - 1)] + played * backingGain
            }
        }
    }

    /** Each channel of the voice under [chunk], -1..1, its speaker's copy taken out, and its [echo] with one. */
    private fun voices(chunk: Chunk): List<FloatArray> {
        val backing = backing
        if (echo == null || backing == null) return voices(chunk, 0)
        val cleaned = echo.clean(EchoStretch(voices(chunk, ECHO_MARGIN), backing.song(chunk)))
        return cleaned.map { it.copyOfRange(ECHO_MARGIN, ECHO_MARGIN + chunk.frames) }
    }

    /** Each channel of the voice under [chunk] and [lead] frames more each end ([Chunk.around]), its copy taken out. */
    private fun voices(chunk: Chunk, lead: Int): List<FloatArray> {
        val frames = chunk.frames + 2 * lead
        val samples = if (lead == 0) chunk.samples else chunk.around
        val reference = if (bleeds.isEmpty()) {
            null
        } else {
            backing?.reference(clock, chunk.first - lead + copyFrom, frames + copyPast - copyFrom)
        }
        return List(voiceChannels) { v ->
            FloatArray(frames) { f ->
                samples.get(f * voiceChannels + v) / 32768f - (reference?.let { bleeds[v].at(it, f, copyFrom) } ?: 0f)
            }
        }
    }

    /** What the speaker played under [chunk] with [ECHO_MARGIN] more each end, from [ECHO_REACH] before ([Echo]). */
    private fun Backing.song(chunk: Chunk) =
        reference(clock, chunk.first - ECHO_MARGIN - ECHO_REACH, chunk.frames + 2 * ECHO_MARGIN + ECHO_REACH)
}

/**
 * The voice's and the backing's gains ([gains]), from [chunks] spread over the take, mixed by [mixer] (the voice
 * alone, its speaker's copy out): the backing's level counted where the voice sounds, and by how far the voice stands
 * over it there in its own pitches ([standsOver]); a [played] part (1) further over ([PLAYED_OVER_DB]), a sung one (0)
 * under, further in the song's gaps ([sungTrimDb]), one in between some of each. A take with [nothing] sung or
 * played in it ([Hearing.heardNothing]), too quiet to raise all the way ([MAX_GAIN]), leaves both as they were: its
 * hiss raised would bury the song.
 */
internal fun balance(
    chunks: List<Chunk>,
    mixer: Mixer,
    played: Float = 1f,
    nothing: Boolean = false,
): Pair<Float, Float> {
    if (chunks.isEmpty()) return gains(0f, 0f)
    val part = mixer.heard(chunks)
    val powers = DoubleArray(part.size) { part[it].power }
    val voice = soundingLevel(powers)
    // Only hiss, too quiet to raise all the way: the take and the song both as they were (Serj's pick, 4.90).
    if (nothing && gainTo(voice, PART) == MAX_GAIN) return 1f to 1f
    val played = mixer.backingAlone?.heard(chunks) ?: return gains(voice, 0f)
    val sounding = sounding(powers)
    val backingLevel = sqrt(sounding.map { played[it].power }.average()).toFloat()
    if (voice == 0f) return gains(0f, backingLevel)
    val over = standsOver(sounding.bands(part), sounding.bands(played))
    val (voiceGain, backingGain) = gains(voice, voice / 10f.pow(over / 20))
    val plain = 20 * log10(voice / backingLevel)
    val down = sungTrimDb(over - plain) * (1 - played)
    return voiceGain * 10f.pow(-down / 20) to backingGain * 10f.pow(-PLAYED_OVER_DB * played / 20)
}

/** How far, in dB, a sung part comes down when it stands [gaps] dB further out in its own pitches than over all. */
internal fun sungTrimDb(gaps: Float): Float {
    // A song silent wherever the part sounds tells of no gaps (endless less endless): the plain step only.
    val share = if (gaps.isNaN()) 0f else ((gaps - GAPS_FROM_DB) / (GAPS_FULL_DB - GAPS_FROM_DB)).coerceIn(0f, 1f)
    return SUNG_DOWN_DB + SUNG_GAPS_DB * share
}

/** The power in each octave band of these chunks of [heard], added up. */
private fun List<Int>.bands(heard: List<Heard>) =
    DoubleArray(heard.first().bands.size) { b -> sumOf { heard[it].bands[b] } }

/** [work] done to each of these, spread over the phone's cores; the results in their order, as [map] gives them. */
internal fun <T, R> List<T>.onCores(work: (T) -> R): List<R> =
    parallelStream().map { work(it) }.collect(Collectors.toList())

/** At most [most] of these, spread evenly from the first. */
internal fun <T> List<T>.spread(most: Int): List<T> = filterIndexed { i, _ -> i % ((size + most - 1) / most) == 0 }

/**
 * The loudness (root mean square) of chunks whose mean powers are [powers], over those that sound ([SOUNDING_POWER]):
 * a part's pauses left out. 0 for none.
 */
internal fun soundingLevel(powers: DoubleArray): Float =
    if (powers.isEmpty()) 0f else sqrt(sounding(powers).map { powers[it] }.average()).toFloat()

/** Which of the chunks whose mean powers are [powers] sound ([SOUNDING_POWER]). */
private fun sounding(powers: DoubleArray): List<Int> {
    if (powers.isEmpty()) return emptyList()
    val loud = powers.sortedArray()[((powers.size - 1) * LOUD_CHUNK).roundToInt()]
    return powers.indices.filter { powers[it] >= loud * SOUNDING_POWER }
}

/** What this mixer makes of each of [chunks], as heard ([heard]): mixed and measured on all cores. */
private fun Mixer.heard(chunks: List<Chunk>): List<Heard> = chunks.onCores { chunk ->
    heard(FloatArray(chunk.frames * channels).also { mix(chunk, it) }, channels, rate)
}

/**
 * What an overdub's mix needs, noted beside its voice ([Takes.mixFile]) from the start, so a take cut off by a kill is
 * mixed too: the [backing] recording, whether it [loop]s, whether the result is a [wav], and the [anchors] and
 * speaker [volumes] as they come. A Music mode take has one too, with no backing: it is raised alone ([raise]).
 */
internal data class MixNote(
    val backing: String,
    val loop: Boolean,
    val wav: Boolean,
    val anchors: List<Anchor> = emptyList(),
    val volumes: List<Volume> = emptyList(),
) {
    /** A Music mode take's: nothing to mix in, only raised ([raise]). */
    val alone get() = backing.isEmpty()

    /** The note's first lines; each anchor and volume follows on a line of its own ([anchorLine], [volumeLine]). */
    fun head() = "$backing\n$loop\n$wav\n"

    companion object {
        /** A Music mode take's note, into a [wav] or an .m4a: no backing ([alone]). */
        fun music(wav: Boolean) = MixNote("", loop = false, wav = wav)

        fun anchorLine(anchor: Anchor) = "${anchor.from} ${anchor.frame} ${anchor.backingUs}\n"

        fun volumeLine(volume: Volume) = "v ${volume.from} ${volume.db}\n"

        /** Null for no note. Only whole lines count: one a kill cut short is left out. */
        fun decode(text: String): MixNote? {
            val lines = text.split('\n').dropLast(1)
            if (lines.size < 3) return null
            val (volumeLines, anchorLines) = lines.drop(3).partition { it.startsWith("v ") }
            val anchors = anchorLines.mapNotNull { line ->
                val numbers = line.split(' ').mapNotNull(String::toLongOrNull)
                if (numbers.size == 3) Anchor(numbers[0], numbers[1], numbers[2]) else null
            }
            val volumes = volumeLines.mapNotNull { line ->
                val parts = line.split(' ')
                val from = parts.getOrNull(1)?.toLongOrNull()
                val db = parts.getOrNull(2)?.toFloatOrNull()
                if (parts.size == 3 && from != null && db != null) Volume(from, db) else null
            }
            return MixNote(lines[0], loop = lines[1].toBoolean(), wav = lines[2].toBoolean(), anchors, volumes)
        }
    }
}
