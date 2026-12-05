package io.github.serhiikazarian.recorder

/** An .m4a take's bitrate per channel. */
const val BIT_RATE_PER_CHANNEL = 128_000

/** Music mode's bitrate per channel; the phone may lower it to what its encoder allows. */
const val MUSIC_BIT_RATE_PER_CHANNEL = 256_000

/** One way to set up a take's recorder: into a raw take or straight into the file, from which microphone path. */
data class TakeWay(val rawTake: Boolean, val source: Int, val channels: Int, val bitRatePerChannel: Int)

/**
 * Every way to set up an .m4a take, best first, to try in turn until the phone takes one. [sources] are the
 * microphone paths, best first, the usual one last ([AudioInput.sources]). Safety comes first (a raw take before
 * writing straight into the file), then music mode's sound, stereo, and music mode's bitrate: each part of music mode
 * the phone refuses is dropped alone, never the rest of it, and never the take. Pure, so the order is tested.
 */
fun takeWays(sources: List<Int>, music: Boolean): List<TakeWay> {
    val rates = if (music) listOf(MUSIC_BIT_RATE_PER_CHANNEL, BIT_RATE_PER_CHANNEL) else listOf(BIT_RATE_PER_CHANNEL)
    return listOf(true, false).flatMap { rawTake ->
        sources.flatMap { source ->
            listOf(2, 1).flatMap { channels -> rates.map { TakeWay(rawTake, source, channels, it) } }
        }
    }
}
