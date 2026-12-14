package io.github.serhiikazarian.recorder

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The speaker's sound still in an instrument part once [Bleed] took out its first millisecond: the room's echo of the
 * song, which a soft guitar half a metre away cannot cover, raised with the part as if it were the part (Serj, 4.84:
 * "barely heard new part"). Worked out pitch by pitch from the last [TAIL] windows of what the speaker played, and
 * taken out. Nothing is turned down: the part played over the song is unlike it moment to moment, so it stays whole.
 * Where the part plays the song's own note, only [UNISON_TAKEN] of the echo there goes, so the part is surely kept
 * (Serj's pick, 4.86). Only as much is taken out as the part is played ([Lead]): a sung part keeps 4.84's sound.
 * Pure, so tests run it.
 */

/** Sound is looked at in windows of this many frames, 21 ms at 48 kHz... */
private const val WINDOW = 1_024

/** ...each this far after the last, half over it. */
private const val HOP = WINDOW / 2

/** The pitches a window tells apart: up to half its rate. */
private const val BINS = WINDOW / 2 + 1

/** The echo is followed over this many windows of what the speaker played, some 170 ms of a room's ring. */
private const val TAIL = 16

/** Keeps the working out steady where the song has little in a pitch... */
private const val ECHO_RIDGE = 1e-2

/** ...and where it has nothing at all. */
private const val TINY = 1e-9

/**
 * A note: a pitch with more power than the mean of the pitches around it ([AROUND] each side, 375 Hz), from
 * [NOTE_FROM] times (none) to [NOTE_FULL] (a clear one), in between in part, so nothing flips on and off...
 */
private const val NOTE_FROM = 2f
private const val NOTE_FULL = 6f
private const val AROUND = 8

/** ...and where the part and the song both clearly have one, only this share of the echo is taken out there. */
private const val UNISON_TAKEN = 0.5f

/** Frames of the voice a chunk is read with on either side: its first and last windows reach past it. */
internal const val ECHO_MARGIN = HOP

/** Frames of the song, before a stretch of voice, that its echo reaches back to. */
internal const val ECHO_REACH = (TAIL - 1) * HOP

/** Each window's fade in and out, the square root of Hann's: in and out again, the halves add up to the sound. */
private val SQRT_HANN = FloatArray(WINDOW) { sqrt(0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
private val COS = FloatArray(WINDOW / 2) { cos(2 * PI * it / WINDOW).toFloat() }
private val SIN = FloatArray(WINDOW / 2) { sin(2 * PI * it / WINDOW).toFloat() }
private val REVERSED = IntArray(WINDOW) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(WINDOW)) }

/**
 * A stretch of the voice's channels, -1..1, [ECHO_MARGIN] longer each end, its speaker's copy ([Bleed]) out, and the
 * song the speaker played under it ([Backing.reference]) from [ECHO_REACH] earlier on. Its first frame on a [HOP].
 */
internal class EchoStretch(val voices: List<FloatArray>, val reference: FloatArray)

/**
 * The echo's path into each channel of the voice: for each pitch, how each of the last [TAIL] windows sounds now; and
 * the [share] of it taken out, 0 to 1.
 */
internal class Echo(private val paths: List<FloatArray>, private val share: Float = 1f) {
    /** [stretch]'s voices with the echo taken out; as long, each. */
    fun clean(stretch: EchoStretch): List<FloatArray> =
        clean(stretch.voices, spectra(stretch.reference, (stretch.voices.first().size - 1) / HOP + TAIL - 1))

    /** [voices], as in an [EchoStretch], with the echo taken out, its song as [songs] windows ([SongWindows]). */
    fun clean(voices: List<FloatArray>, songs: Array<FloatArray>): List<FloatArray> {
        val count = (voices.first().size - 1) / HOP
        return voices.mapIndexed { c, voice -> clean(voice, songs, paths[c], count) }
    }

    private fun clean(voice: FloatArray, songs: Array<FloatArray>, path: FloatArray, count: Int): FloatArray {
        val out = FloatArray(voice.size)
        val re = FloatArray(WINDOW)
        val im = FloatArray(WINDOW)
        val echo = FloatArray(2 * BINS)
        for (j in 0 until count) {
            spectrum(voice, j * HOP, re, im)
            for (k in 0 until BINS) {
                var er = 0f
                var ei = 0f
                for (d in 0 until TAIL) {
                    val x = songs[j + TAIL - 1 - d]
                    val h = (k * TAIL + d) * 2
                    er += path[h] * x[2 * k] - path[h + 1] * x[2 * k + 1]
                    ei += path[h] * x[2 * k + 1] + path[h + 1] * x[2 * k]
                }
                echo[2 * k] = er
                echo[2 * k + 1] = ei
            }
            val unison = unison(re, im, echo)
            for (k in 0 until BINS) {
                val taken = share * (1f - (1f - UNISON_TAKEN) * unison[k])
                re[k] -= taken * echo[2 * k]
                im[k] -= taken * echo[2 * k + 1]
            }
            for (k in BINS until WINDOW) {
                re[k] = re[WINDOW - k]
                im[k] = -im[WINDOW - k]
            }
            fft(re, im, inverse = true)
            for (n in 0 until minOf(WINDOW, out.size - j * HOP)) out[j * HOP + n] += re[n] * SQRT_HANN[n] / WINDOW
        }
        return out
    }
}

/**
 * The song's windows under chunk after chunk, as [Echo.clean] takes them. A chunk's echo reaches [TAIL] windows back,
 * into the chunk before's: those it shares with the last chunk asked for are kept, not worked out again. A window
 * kept is used only where it holds the same song, so all is exactly as worked out afresh. One per thread.
 */
internal class SongWindows {
    private var keptFrom = 0L
    private var keptEnd = 0L
    private var kept = emptyArray<FloatArray>()

    /** The windows of [frames] of the song from its frame [from], whose samples [song] gives (from, how many). */
    fun of(from: Long, frames: Int, song: (Long, Int) -> FloatArray): Array<FloatArray> {
        val end = from + frames
        val known = Array((frames - ECHO_REACH - 1) / HOP + TAIL - 1) { kept(from + it * HOP, end) }
        val lo = known.indexOfFirst { it == null }
        if (lo >= 0) {
            val hi = known.indexOfLast { it == null }
            // As far as the song goes, no further: a window past its end is silent there, as worked out afresh.
            val fresh = spectra(song(from + lo * HOP, minOf((hi - lo) * HOP + WINDOW, frames - lo * HOP)), hi - lo + 1)
            for (i in lo..hi) known[i] = fresh[i - lo]
        }
        kept = known.requireNoNulls()
        keptFrom = from
        keptEnd = end
        return kept
    }

    /** The window kept from the song's frame [at], if it holds what one of a song ending at [end] would. */
    private fun kept(at: Long, end: Long): FloatArray? {
        val skip = at - keptFrom
        if (skip < 0 || skip % HOP != 0L || skip / HOP >= kept.size) return null
        val whole = at + WINDOW <= minOf(end, keptEnd)
        return if (whole || end == keptEnd) kept[(skip / HOP).toInt()] else null
    }
}

/** How clearly, 0 to 1, the part (the window [re], [im], less its [echo]) and the song's [echo] share each note. */
private fun unison(re: FloatArray, im: FloatArray, echo: FloatArray): FloatArray {
    val part = notes(FloatArray(BINS) { k -> squared(re[k] - echo[2 * k], im[k] - echo[2 * k + 1]) })
    val song = notes(FloatArray(BINS) { k -> squared(echo[2 * k], echo[2 * k + 1]) })
    return FloatArray(BINS) { part[it] * song[it] }
}

/** How clearly, 0 to 1, [power], one per pitch, has a note at each ([NOTE_FROM], [NOTE_FULL]); none in silence. */
internal fun notes(power: FloatArray): FloatArray = FloatArray(BINS) { k ->
    val around = maxOf(0, k - AROUND)..minOf(BINS - 1, k + AROUND)
    val mean = around.sumOf { power[it].toDouble() } / (around.last - around.first + 1)
    if (mean > 0) ((power[k] / mean - NOTE_FROM) / (NOTE_FULL - NOTE_FROM)).toFloat().coerceIn(0f, 1f) else 0f
}

private fun squared(re: Float, im: Float) = re * re + im * im

/**
 * The echo's path into each channel, from [stretches]: by least squares, pitch by pitch, over the windows wholly in
 * them. What is played over the song is unlike it, so it adds nothing to the path, however loud. [share] of it is taken
 * out ([Echo]).
 */
internal fun fitEcho(stretches: List<EchoStretch>, share: Float = 1f): Echo {
    val whole = stretches.map { (it.voices.first().size - WINDOW) / HOP + 1 }
    val songs = stretches.indices.map { spectra(stretches[it].reference, whole[it] + TAIL - 1) }
    val paths = stretches.first().voices.indices.map { c ->
        val voices = stretches.indices.map { spectra(stretches[it].voices[c], whole[it]) }
        joined((0 until BINS).toList().onCores { k -> fitPitch(k, voices, songs) })
    }
    return Echo(paths, share)
}

/** The path at pitch [k]: [TAIL] taps, each real and imaginary, that make [songs]' windows most like [voices]'. */
private fun fitPitch(k: Int, voices: List<Array<FloatArray>>, songs: List<Array<FloatArray>>): FloatArray {
    // The song's likeness to itself between taps (a, b) and to the voice, as complex numbers: real, imaginary.
    val auto = Array(TAIL) { DoubleArray(2 * TAIL) }
    val cross = DoubleArray(2 * TAIL)
    for (s in voices.indices) {
        for (j in voices[s].indices) {
            val yr = voices[s][j][2 * k].toDouble()
            val yi = voices[s][j][2 * k + 1].toDouble()
            for (a in 0 until TAIL) {
                val xa = songs[s][j + TAIL - 1 - a]
                val ar = xa[2 * k].toDouble()
                val ai = xa[2 * k + 1].toDouble()
                cross[2 * a] += ar * yr + ai * yi
                cross[2 * a + 1] += ar * yi - ai * yr
                for (b in a until TAIL) {
                    val xb = songs[s][j + TAIL - 1 - b]
                    auto[a][2 * b] += ar * xb[2 * k] + ai * xb[2 * k + 1]
                    auto[a][2 * b + 1] += ar * xb[2 * k + 1] - ai * xb[2 * k]
                }
            }
        }
    }
    // Hermitian, so only a <= b was added up; as real equations: [re -im; im re], real parts first.
    val re = { a: Int, b: Int -> if (a <= b) auto[a][2 * b] else auto[b][2 * a] }
    val im = { a: Int, b: Int -> if (a <= b) auto[a][2 * b + 1] else -auto[b][2 * a + 1] }
    val equations = { i: Int, j: Int ->
        val (a, b) = i % TAIL to j % TAIL
        val value = when {
            i < TAIL == j < TAIL -> re(a, b)
            i < TAIL -> -im(a, b)
            else -> im(a, b)
        }
        if (i == j) value * (1 + ECHO_RIDGE) + TINY else value
    }
    val taps = solve(2 * TAIL, equations, DoubleArray(2 * TAIL) { cross[2 * (it % TAIL) + it / TAIL] })
    return FloatArray(2 * TAIL) { if (it % 2 == 0) taps[it / 2] else taps[TAIL + it / 2] }
}

/** [count] windows of [x] from its start, a [HOP] apart, each as [BINS] pitches: real and imaginary in turn. */
private fun spectra(x: FloatArray, count: Int): Array<FloatArray> {
    val re = FloatArray(WINDOW)
    val im = FloatArray(WINDOW)
    return Array(count) { j ->
        spectrum(x, j * HOP, re, im)
        FloatArray(2 * BINS) { if (it % 2 == 0) re[it / 2] else im[it / 2] }
    }
}

/** The window of [x] from [at] into [re] and [im], faded in and out; silence past its end. */
private fun spectrum(x: FloatArray, at: Int, re: FloatArray, im: FloatArray) {
    for (n in 0 until WINDOW) {
        re[n] = if (at + n < x.size) x[at + n] * SQRT_HANN[n] else 0f
        im[n] = 0f
    }
    fft(re, im, inverse = false)
}

/** Fourier's transform of a [WINDOW] in place, or back ([inverse]: unscaled, so [WINDOW] times over). */
private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
    for (i in 0 until WINDOW) {
        val j = REVERSED[i]
        if (j > i) {
            re[i] = re[j].also { re[j] = re[i] }
            im[i] = im[j].also { im[j] = im[i] }
        }
    }
    var size = 2
    while (size <= WINDOW) {
        val half = size / 2
        val step = WINDOW / size
        for (start in 0 until WINDOW step size) {
            for (k in 0 until half) {
                val c = COS[k * step]
                val s = if (inverse) SIN[k * step] else -SIN[k * step]
                val a = start + k
                val b = a + half
                val tr = re[b] * c - im[b] * s
                val ti = re[b] * s + im[b] * c
                re[b] = re[a] - tr
                im[b] = im[a] - ti
                re[a] += tr
                im[a] += ti
            }
        }
        size *= 2
    }
}
