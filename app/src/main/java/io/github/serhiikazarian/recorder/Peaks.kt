package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** AAC packs 1024 samples per channel into each frame. */
private const val SAMPLES_PER_FRAME = 1024

/** At most this many frames are decoded, about 20 seconds of audio, however long the recording. */
private const val FRAME_BUDGET = 1_000

/** How long to wait for the decoder when there is nothing to hand it. */
private const val TIMEOUT_US = 5_000L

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
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val format = extractor.selectAudioTrack()
        val durationUs = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1)
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val stride = frameStride(durationUs, sampleRate, FRAME_BUDGET)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()

        val peaks = FloatArray(count)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
            currentCoroutineContext().ensureActive()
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
                    repeat(stride) { extractor.advance() }
                }
            }
            // Waits only when there was nothing to hand over: the decoder is busy and answers shortly.
            val index = codec.dequeueOutputBuffer(info, if (fed) 0 else TIMEOUT_US)
            if (index < 0) continue
            val slice = (info.presentationTimeUs * count / durationUs).toInt().coerceIn(0, count - 1)
            // 16-bit samples; every 8th is plenty for a picture this coarse.
            val samples = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            var peak = peaks[slice]
            for (i in 0 until samples.remaining() step 8) peak = max(peak, abs(samples.get(i).toInt()) / 32768f)
            peaks[slice] = peak
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        val loudest = peaks.max()
        if (loudest > 0f) for (i in peaks.indices) peaks[i] /= loudest
        return peaks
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
    val frames = durationUs * sampleRate / 1_000_000 / SAMPLES_PER_FRAME
    return ((frames + budget - 1) / budget).toInt().coerceAtLeast(1)
}
