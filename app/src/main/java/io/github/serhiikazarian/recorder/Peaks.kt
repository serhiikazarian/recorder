package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/**
 * A rough picture of a recording's loudness: the recording is decoded once and split into
 * [count] equal slices, each given its loudest sample, scaled so the loudest slice is 1.
 * Blocking: call off the main thread. Throws if the file cannot be decoded.
 */
fun readPeaks(context: Context, uri: Uri, count: Int): FloatArray {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val durationUs = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()

        val peaks = FloatArray(count)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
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

private const val TIMEOUT_US = 10_000L
