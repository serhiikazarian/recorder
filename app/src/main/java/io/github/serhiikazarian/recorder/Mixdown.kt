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
import java.nio.ShortBuffer
import java.nio.channels.FileChannel

/** Frames mixed at a time. */
private const val MIX_FRAMES = 4_096

/** The most of a decoded backing that is mixed: what one mapping of a file reaches, some 3 hours of stereo. */
private const val MAX_BACKING_BYTES = Int.MAX_VALUE.toLong()

/** At most how many chunks of the voice the speaker's copy in it is worked out from: some 1 s, spread over the take. */
private const val FIT_STRETCHES = 12

/** A backing being decoded is written here first, beside where it goes once whole. */
private const val PART_EXTENSION = ".part"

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
     * Decodes the overdub [uri]'s backing ([note]) once, into [Takes.backingFile]: started with the take, so Stop
     * finds it ready, and [write] waits for one under way. Throws if it cannot. Blocking.
     */
    @Synchronized
    fun prepare(context: Context, uri: Uri, note: MixNote): File {
        val file = Takes.backingFile(context, uri)
        if (file.exists()) return file
        // Whole or not there at all: a kill halfway leaves only the part.
        val part = File(file.path + PART_EXTENSION)
        decode(context, Uri.parse(note.backing), part)
        check(part.renameTo(file)) { "Could not keep $file" }
        return file
    }

    /**
     * Writes the overdub [uri] into [target], a WAV or an .m4a as [note] says: the WAV raw take [voice] and the
     * note's backing ([prepare]). A backing that cannot be read leaves the voice alone. How long it is, in ms. Throws
     * when it could not; the voice is untouched. Blocking.
     */
    fun write(context: Context, uri: Uri, voice: File, note: MixNote, target: FileDescriptor): Long =
        FileInputStream(voice).channel.use { from ->
            val layout = checkNotNull(readWavLayout(from)) { "No sound in $voice" }
            check(layout.frames > 0) { "No sound in $voice" }
            val backing = try {
                map(prepare(context, uri, note), note.loop)
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the backing ${note.backing}; the voice goes alone", e)
                null
            }
            val clock = BackingClock(note.anchors, layout.sampleRate, backing?.rate ?: layout.sampleRate)
            val bleeds = backing?.let { fitBleeds(from, layout, it, clock) }.orEmpty()
            val voiceLevel = measure(from, layout, Mixer(layout.channels, backing, clock, 1f to 0f, bleeds))
            val backingLevel = backing?.let { measure(from, layout, Mixer(layout.channels, it, clock, 0f to 1f)) } ?: 0f
            val bleedLevel = bleeds.maxOfOrNull { it?.level ?: 0f } ?: 0f
            val gains = voiceGain(voiceLevel, backingLevel, bleedLevel) to 1f
            val mixer = Mixer(layout.channels, backing, clock, gains, bleeds)
            val channels = mixer.channels
            val gain = mixGain(measure(from, layout, mixer), backingLevel)
            val samples = ShortArray(MIX_FRAMES * channels)
            val sink = if (note.wav) WavSink(target, layout, channels) else AacSink(target, layout.sampleRate, channels)
            sink.use {
                mixAll(from, layout, mixer) { out, n ->
                    for (i in 0 until n * channels) samples[i] = mixSample(out[i], gain)
                    it.write(samples, n * channels)
                }
                it.finish()
            }
            layout.durationMs
        }

    /** How loud ([Loudness]) what [mixer] makes is, from every [MEASURE_EVERY]th chunk. */
    private fun measure(voice: FileChannel, layout: WavLayout, mixer: Mixer): Float {
        val loudness = Loudness()
        mixAll(voice, layout, mixer, every = MEASURE_EVERY) { out, n ->
            for (i in 0 until n * mixer.channels) loudness.add(out[i])
        }
        return loudness.level()
    }

    /** The speaker's copy in each channel of the voice ([fitBleed]), from [FIT_STRETCHES] chunks spread over it. */
    private fun fitBleeds(voice: FileChannel, layout: WavLayout, backing: Backing, clock: BackingClock): List<Bleed?> {
        val chunks = (layout.frames + MIX_FRAMES - 1) / MIX_FRAMES
        val every = ((chunks + FIT_STRETCHES - 1) / FIT_STRETCHES).toInt()
        val stretches = List(layout.channels) { mutableListOf<Stretch>() }
        chunks(voice, layout, every) { samples, first, frames ->
            val reference = backing.reference(clock, first, frames)
            stretches.forEachIndexed { c, list ->
                list += Stretch(FloatArray(frames) { samples.get(it * layout.channels + c) / 32768f }, reference)
            }
        }
        return stretches.map(::fitBleed)
    }

    /** Mixes the voice a chunk at a time, only every [every]th chunk, handing [onChunk] each and its frames. */
    private inline fun mixAll(
        voice: FileChannel,
        layout: WavLayout,
        mixer: Mixer,
        every: Int = 1,
        onChunk: (out: FloatArray, frames: Int) -> Unit,
    ) {
        val out = FloatArray(MIX_FRAMES * mixer.channels)
        chunks(voice, layout, every) { samples, first, frames ->
            mixer.mix(samples, first, frames, out)
            onChunk(out, frames)
        }
    }

    /** Reads the voice a chunk at a time, every [every]th one only, handing [onChunk] its samples and frames. */
    private inline fun chunks(
        voice: FileChannel,
        layout: WavLayout,
        every: Int,
        onChunk: (samples: ShortBuffer, first: Long, frames: Int) -> Unit,
    ) {
        val bytes = ByteBuffer.allocate(MIX_FRAMES * layout.frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        var frame = 0L
        var chunk = 0
        while (frame < layout.frames) {
            val frames = minOf(MIX_FRAMES.toLong(), layout.frames - frame).toInt()
            if (chunk++ % every == 0) {
                bytes.clear()
                bytes.limit(frames * layout.frameBytes)
                while (bytes.hasRemaining()) {
                    check(voice.read(bytes, layout.dataStart + frame * layout.frameBytes + bytes.position()) > 0) {
                        "The voice ended early"
                    }
                }
                bytes.flip()
                onChunk(bytes.asShortBuffer(), frame, frames)
            }
            frame += frames
        }
    }

    /** Decodes [uri] whole into the WAV [to]. Throws if it cannot. */
    private fun decode(context: Context, uri: Uri, to: File) {
        FileOutputStream(to).buffered(Recordings.RAW_READ_BYTES).use { out ->
            var started = false
            decodeAudio(context, uri, stride = { 1 }) { _, samples, format ->
                if (!started) {
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    out.write(wavHeader(rate, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), 0))
                    started = true
                }
                val bytes = ByteBuffer.allocate(samples.remaining() * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(samples)
                out.write(bytes.array())
            }
            check(started) { "No sound in $uri" }
        }
    }

    /** The decoded backing [file], mapped: read as needed, never all at once. */
    private fun map(file: File, loop: Boolean): Backing = RandomAccessFile(file, "r").channel.use { channel ->
        val layout = checkNotNull(readWavLayout(channel)) { "No sound in $file" }
        val bytes = minOf(layout.dataBytes, MAX_BACKING_BYTES / layout.frameBytes * layout.frameBytes)
        // Stays readable once the file is closed, and deleted.
        val samples = channel.map(FileChannel.MapMode.READ_ONLY, layout.dataStart, bytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        Backing(samples, layout.channels, layout.sampleRate, bytes / layout.frameBytes, loop)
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
