package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** At most this many frames are decoded, about 20 seconds of audio, however long the recording. */
private const val FRAME_BUDGET = 1_000

/** Every this many samples is read for a slice's loudest: plenty for a picture this coarse. */
private const val PEAK_SAMPLE_STEP = 8

/** How long to wait for the decoder when there is nothing to hand it. */
internal const val DECODE_WAIT_US = 5_000L

/** How long the decoder may go without taking or giving anything before the file is given up as undecodable. */
internal const val DECODER_STALL_MS = 10_000L

/**
 * A rough picture of a recording's loudness: [count] equal slices, each given its loudest sample,
 * scaled so the loudest slice is 1. A long recording is sampled rather than decoded whole (see
 * [frameStride]), so this takes about as long for three hours as for a minute. [Waveforms] keeps
 * the results, so most are read only once.
 * Stops as soon as its coroutine is cancelled. Throws if the file cannot be decoded.
 */
suspend fun readPeaks(context: Context, uri: Uri, count: Int): FloatArray =
    // A WAV is read straight, with no decoder (see [wavPeaks]).
    Recordings.withWav(context, uri) { file, layout ->
        wavPeaks(layout, count) { at, into -> file.read(ByteBuffer.wrap(into), at) }
    } ?: decodeAudioPeaks(context, uri, count)

/** [readPeaks] for a compressed recording: decodes a share of its frames. */
private suspend fun decodeAudioPeaks(context: Context, uri: Uri, count: Int): FloatArray {
    val peaks = FloatArray(count)
    var durationUs = 1L
    decodeAudio(
        context,
        uri,
        stride = { format ->
            durationUs = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1)
            frameStride(durationUs, format.getInteger(MediaFormat.KEY_SAMPLE_RATE), FRAME_BUDGET)
        },
    ) { timeUs, samples, _ ->
        currentCoroutineContext().ensureActive()
        val slice = (timeUs * count / durationUs).toInt().coerceIn(0, count - 1)
        var peak = peaks[slice]
        for (i in 0 until samples.remaining() step PEAK_SAMPLE_STEP) {
            peak =
                max(peak, abs(samples.get(i).toInt()) / FULL_SCALE)
        }
        peaks[slice] = peak
        true
    }
    return scaledToLoudest(peaks)
}

/** [peaks], scaled in place so the loudest is 1; left as they are when all are silent. */
internal fun scaledToLoudest(peaks: FloatArray): FloatArray {
    val loudest = peaks.max()
    if (loudest > 0f) for (i in peaks.indices) peaks[i] /= loudest
    return peaks
}

/**
 * Decodes the sound of [uri] into 16-bit samples. [stride] reads the track's format and says how far to step through
 * its frames: 1 decodes every one, 3 every third ([frameStride]); with [run] over 1, runs of that many frames in a row,
 * every third run. [fromUs] starts there: the frames before it are stepped over, never decoded.
 * [onSound] hears each piece: its time, its samples and the decoder's format, which says their rate and channels;
 * false stops there. Throws if the file cannot be decoded, also when the decoder goes [DECODER_STALL_MS]
 * without answering, so a file it stalls on never holds its thread.
 */
internal inline fun decodeAudio(
    context: Context,
    uri: Uri,
    stride: (MediaFormat) -> Int,
    run: Int = 1,
    fromUs: Long = 0,
    onSound: (timeUs: Long, samples: ShortBuffer, format: MediaFormat) -> Boolean,
) {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val format = extractor.selectAudioTrack()
        while (extractor.sampleTime in 0 until fromUs) extractor.advance()
        val step = stride(format)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var read = 0
        var answeredAt = SystemClock.elapsedRealtime()
        while (true) {
            // Hands the decoder every frame it has room for, without waiting. Feeding one frame and
            // then waiting for its sound made every frame cost a round trip, seconds in all.
            var fed = false
            while (!inputDone) {
                val index = codec.dequeueInputBuffer(0)
                if (index < 0) break
                fed = true
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    // Skipped frames are never decoded. The next one decodes without its neighbour,
                    // slightly off at its edges, which a picture this coarse never shows. Stepping,
                    // never seeking: a seek can land behind where it started and go round in circles.
                    repeat(if (++read % run == 0) 1 + (step - 1) * run else 1) { extractor.advance() }
                }
            }
            // Waits only when there was nothing to hand over: the decoder is busy and answers shortly.
            val index = codec.dequeueOutputBuffer(info, if (fed) 0 else DECODE_WAIT_US)
            if (fed || index >= 0) answeredAt = SystemClock.elapsedRealtime()
            check(SystemClock.elapsedRealtime() - answeredAt < DECODER_STALL_MS) { "The decoder stalled on $uri" }
            if (index < 0) continue
            val output = codec.getOutputBuffer(index)!!
            val samples = output.order(ByteOrder.nativeOrder()).asShortBuffer()
            val more = onSound(info.presentationTimeUs, samples, codec.outputFormat)
            codec.releaseOutputBuffer(index, false)
            if (!more || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    } finally {
        decoder?.release()
        extractor.release()
    }
}

/**
 * How far to step through the frames so no more than [budget] of them are decoded:
 * 1 decodes every frame, 3 every third. Spread evenly, so every slice still gets its share.
 */
internal fun frameStride(durationUs: Long, sampleRate: Int, budget: Int): Int {
    val frames = durationUs * sampleRate / 1_000_000 / SAMPLES_PER_AAC_FRAME
    return ((frames + budget - 1) / budget).toInt().coerceAtLeast(1)
}
