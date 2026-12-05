package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Frames mixed at a time. */
private const val MIX_FRAMES = 4_096

/** The most of a decoded backing that is mixed: what one mapping of a file reaches, some 3 hours of stereo. */
private const val MAX_BACKING_BYTES = Int.MAX_VALUE.toLong()

/** Each step of the writing, of [STEPS]: decoding the backing, measuring the mix, writing it. */
private const val STEPS = 3

/**
 * Writes an overdub out (see Mix.kt): its voice, a WAV raw take recorded on the clean path, and its backing, decoded
 * from the recording it played, mixed in step, each at its loudness, then the whole at its own.
 */
internal object Mixdown {
    private const val TAG = "Mixdown"

    /** Starts the note of the overdub [uri], before it records. Throws if it could not be written. */
    fun begin(context: Context, uri: Uri, note: MixNote) = Takes.mixFile(context, uri).writeText(note.head())

    /** Adds [anchor] to the note of [uri]. Blocking. */
    fun note(context: Context, uri: Uri, anchor: Anchor) {
        try {
            Takes.mixFile(context, uri).appendText(MixNote.anchorLine(anchor))
        } catch (e: IOException) {
            // The mix then keeps the voice and the backing as they were started; never worth stopping a take for.
            Log.w(TAG, "Could not note $anchor", e)
        }
    }

    /** The note of the overdub [uri]; null for any other take. Throws when it is there but cannot be read. */
    fun read(context: Context, uri: Uri): MixNote? =
        Takes.mixFile(context, uri).takeIf { it.exists() }?.let { MixNote.decode(it.readText()) }

    /**
     * Writes the overdub into [target], a WAV or an .m4a as [note] says: the WAV raw take [voice] and the note's
     * backing, decoded into [decoded] meanwhile. A backing that cannot be read leaves the voice alone. How long it is,
     * in ms. [onProgress] hears how far it has got, 0 to 1. Throws when it could not; the voice is untouched. Blocking.
     */
    fun write(
        context: Context,
        voice: File,
        decoded: File,
        note: MixNote,
        target: FileDescriptor,
        onProgress: (Float) -> Unit,
    ): Long = FileInputStream(voice).channel.use { from ->
        val layout = checkNotNull(readWavLayout(from)) { "No sound in $voice" }
        check(layout.frames > 0) { "No sound in $voice" }
        var hundredths = 0
        val step = { done: Int, share: Float ->
            val now = ((done + share) * 100 / STEPS).toInt()
            if (now > hundredths) {
                hundredths = now
                onProgress(now / 100f)
            }
        }
        try {
            val (backing, backingLevel) = try {
                decode(context, Uri.parse(note.backing), decoded, note.loop) { step(0, it) }
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the backing ${note.backing}; the voice goes alone", e)
                null to 0f
            }
            val clock = BackingClock(note.anchors, layout.sampleRate, backing?.rate ?: layout.sampleRate)
            val voiceAlone = Mixer(layout.channels, null, clock, 1f to 0f)
            val voiceLevel = Loudness()
            mixAll(from, layout, voiceAlone) { out, n, _ -> voiceLevel.addAll(out, n * voiceAlone.channels) }
            val mixer = Mixer(layout.channels, backing, clock, partGains(voiceLevel.level(), backingLevel))
            val channels = mixer.channels
            val mixed = Loudness()
            mixAll(from, layout, mixer) { out, n, share ->
                mixed.addAll(out, n * channels)
                step(1, share)
            }
            val gain = mixGain(mixed.level())
            val samples = ShortArray(MIX_FRAMES * channels)
            val sink = if (note.wav) WavSink(target, layout, channels) else AacSink(target, layout.sampleRate, channels)
            sink.use {
                mixAll(from, layout, mixer) { out, n, share ->
                    for (i in 0 until n * channels) samples[i] = mixSample(out[i], gain)
                    it.write(samples, n * channels)
                    step(2, share)
                }
                it.finish()
            }
            layout.durationMs
        } finally {
            decoded.delete()
        }
    }

    private fun Loudness.addAll(samples: FloatArray, count: Int) {
        for (i in 0 until count) add(samples[i])
    }

    /** Mixes the whole voice a chunk at a time, handing [onChunk] each, its frames, and how far it has got, 0 to 1. */
    private inline fun mixAll(
        voice: FileChannel,
        layout: WavLayout,
        mixer: Mixer,
        onChunk: (out: FloatArray, frames: Int, share: Float) -> Unit,
    ) {
        val bytes = ByteBuffer.allocate(MIX_FRAMES * layout.frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(MIX_FRAMES * mixer.channels)
        var frame = 0L
        while (frame < layout.frames) {
            val frames = minOf(MIX_FRAMES.toLong(), layout.frames - frame).toInt()
            bytes.clear()
            bytes.limit(frames * layout.frameBytes)
            while (bytes.hasRemaining()) {
                check(voice.read(bytes, layout.dataStart + frame * layout.frameBytes + bytes.position()) > 0) {
                    "The voice ended early"
                }
            }
            bytes.flip()
            mixer.mix(bytes.asShortBuffer(), frame, frames, out)
            frame += frames
            onChunk(out, frames, frame.toFloat() / layout.frames)
        }
    }

    /**
     * Decodes the backing [uri] whole into the WAV [to] and maps it; with its loudness level. [onProgress] hears how
     * far it has got, 0 to 1. Throws if it cannot.
     */
    private fun decode(
        context: Context,
        uri: Uri,
        to: File,
        loop: Boolean,
        onProgress: (Float) -> Unit,
    ): Pair<Backing, Float> {
        val loudness = Loudness()
        var durationUs = 1L
        FileOutputStream(to).buffered(Recordings.RAW_READ_BYTES).use { out ->
            var started = false
            decodeAudio(
                context,
                uri,
                stride = { format ->
                    durationUs = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1)
                    1
                },
            ) { timeUs, samples, format ->
                if (!started) {
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    out.write(wavHeader(rate, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), 0))
                    started = true
                }
                val bytes = ByteBuffer.allocate(samples.remaining() * 2).order(ByteOrder.LITTLE_ENDIAN)
                while (samples.hasRemaining()) {
                    val sample = samples.get()
                    loudness.add(sample / 32768f)
                    bytes.putShort(sample)
                }
                out.write(bytes.array())
                onProgress((timeUs.toFloat() / durationUs).coerceIn(0f, 1f))
            }
            check(started) { "No sound in $uri" }
        }
        val backing = RandomAccessFile(to, "r").channel.use { channel ->
            val layout = checkNotNull(readWavLayout(channel)) { "Could not decode $uri" }
            val bytes = minOf(layout.dataBytes, MAX_BACKING_BYTES / layout.frameBytes * layout.frameBytes)
            // Stays readable once the file is closed, and deleted.
            val samples = channel.map(FileChannel.MapMode.READ_ONLY, layout.dataStart, bytes)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
            Backing(samples, layout.channels, layout.sampleRate, bytes / layout.frameBytes, loop)
        }
        return backing to loudness.level()
    }

    /** Where the mix goes, 16-bit samples at a time. */
    private interface Sink : Closeable {
        fun write(samples: ShortArray, count: Int)

        /** Writes out what is still held; the file is then whole. */
        fun finish()
    }

    /** Into a WAV, under a header that says how long it is: as long as the voice [layout], in [channels]. */
    private class WavSink(target: FileDescriptor, layout: WavLayout, channels: Int) : Sink {
        // Not closed: the descriptor is the caller's.
        private val out = FileOutputStream(target).buffered(Recordings.RAW_READ_BYTES)
        private val bytes = ByteBuffer.allocate(MIX_FRAMES * channels * 2).order(ByteOrder.LITTLE_ENDIAN)

        init {
            out.write(wavHeader(layout.sampleRate, channels, layout.frames * channels * 2))
        }

        override fun write(samples: ShortArray, count: Int) {
            bytes.clear()
            bytes.asShortBuffer().put(samples, 0, count)
            out.write(bytes.array(), 0, count * 2)
        }

        override fun finish() = out.flush()

        override fun close() = Unit
    }

    /** Into an .m4a, encoded as an .m4a take is: AAC at its bitrate. */
    private class AacSink(target: FileDescriptor, private val rate: Int, private val channels: Int) : Sink {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val muxer: MediaMuxer
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var frames = 0L

        init {
            try {
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE_PER_CHANNEL * channels)
                }
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                muxer = MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } catch (e: Exception) {
                codec.release()
                throw e
            }
        }

        override fun write(samples: ShortArray, count: Int) {
            var done = 0
            while (done < count) {
                val index = codec.dequeueInputBuffer(DECODE_WAIT_US)
                if (index >= 0) {
                    val input = codec.getInputBuffer(index)!!.order(ByteOrder.nativeOrder())
                    val n = minOf(count - done, input.remaining() / 2 / channels * channels)
                    input.asShortBuffer().put(samples, done, n)
                    codec.queueInputBuffer(index, 0, n * 2, timeUs(), 0)
                    frames += n / channels
                    done += n
                }
                drain(wait = false)
            }
        }

        override fun finish() {
            while (true) {
                val index = codec.dequeueInputBuffer(DECODE_WAIT_US)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, timeUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(wait = false)
            }
            while (!drain(wait = true)) Unit
            muxer.stop()
        }

        override fun close() {
            codec.release()
            muxer.release()
        }

        private fun timeUs() = frames * 1_000_000 / rate

        /** Hands what the encoder made to the file, waiting a moment for it with [wait]. True once the last is in. */
        private fun drain(wait: Boolean): Boolean {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (wait) DECODE_WAIT_US else 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    index >= 0 -> {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0) muxer.writeSampleData(track, codec.getOutputBuffer(index)!!, info)
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                    }
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                }
            }
        }
    }
}
