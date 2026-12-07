package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Frames mixed at a time. */
private const val MIX_FRAMES = 4_096

/** Chunks mixed at once, spread over the phone's cores, then written in order: some 2.7 s of sound. */
private const val BATCH_CHUNKS = 32

/** The most of a decoded backing that is mixed: what one mapping of a file reaches, some 3 hours of stereo. */
private const val MAX_BACKING_BYTES = Int.MAX_VALUE.toLong()

/** At most how many chunks of the voice the mix is worked out from: some 11 s, spread over the take. */
private const val SAMPLED_CHUNKS = 128

/** Of those, at most how many the speaker's copy in it is worked out from: some 1 s. */
private const val FIT_STRETCHES = 12

/** Music's other usual rate besides the phone's 48 kHz: an overdub's voice recorded at it converts nothing. */
private const val CD_RATE = 44_100

/** A backing being decoded is written here first, beside where it goes once whole. */
private const val PART_EXTENSION = ".part"

/** How long the encoder may go without taking or giving anything before the save gives up, to try again later. */
private const val ENCODER_STALL_MS = 10_000L

/** How much of the backing past the voice's length its save decodes, in µs: far more than the clocks ever drift. */
private const val BACKING_SPARE_US = 10_000_000L

/**
 * Writes an overdub out (see Mix.kt): its voice, a WAV raw take recorded on the clean path, and its backing, decoded
 * from the recording it played, mixed in step, each at its loudness, then the whole at its own. A Music mode take,
 * recorded the same way, is only raised ([raise]).
 */
internal object Mixdown {
    private const val TAG = "Mixdown"

    /** Starts the note of the overdub [uri], before it records. Throws if it could not be written. */
    fun begin(context: Context, uri: Uri, note: MixNote) = Takes.mixFile(context, uri).writeText(note.head())

    /** Keeps the note's lines whole; apart from [prepare]'s lock, so a decoding backing never holds up the timing. */
    private val noting = Any()

    /** How much of its backing, in µs, each overdub being saved needs, by take: a decoding under way stops there. */
    private val neededUs = ConcurrentHashMap<Uri, Long>()

    /**
     * Adds [line] ([MixNote.anchorLine], [MixNote.volumeLine]) to the note of [uri], while there is one: one that comes
     * after the take is saved is let go. Blocking.
     */
    fun note(context: Context, uri: Uri, line: String) {
        synchronized(noting) {
            try {
                Takes.mixFile(context, uri).takeIf { it.exists() }?.appendText(line)
            } catch (e: IOException) {
                // The mix then keeps things as they were started; never worth stopping a take for.
                Log.w(TAG, "Could not note $line", e)
            }
        }
    }

    /**
     * The rate an overdub of [backing] records its voice at: the backing's own at 44.1 kHz, so its sound goes into the
     * mix untouched, rather than turned into 48 kHz's frames ([Backing.sample]); else the usual [WavTake.RATE].
     */
    fun voiceRate(context: Context, backing: Uri): Int {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, backing, null)
            val rate = extractor.selectAudioTrack().getInteger(MediaFormat.KEY_SAMPLE_RATE)
            if (rate == CD_RATE) rate else WavTake.RATE
        } catch (e: Exception) {
            WavTake.RATE
        } finally {
            extractor.release()
        }
    }

    /** The note of the overdub [uri]; null for any other take. Throws when it is there but cannot be read. */
    fun read(context: Context, uri: Uri): MixNote? =
        Takes.mixFile(context, uri).takeIf { it.exists() }?.let { MixNote.decode(it.readText()) }

    /**
     * Decodes the overdub [uri]'s backing ([note]) once, into [Takes.backingFile]: started with the take, so Stop
     * finds it ready, and [write] waits for one under way, which stops once past what the save needs ([neededUs]).
     * One whose take was discarded (its note gone) stops and is not kept. Throws if it cannot. Blocking.
     */
    @Synchronized
    fun prepare(context: Context, uri: Uri, note: MixNote): File {
        val file = Takes.backingFile(context, uri)
        if (file.exists()) return file
        // Whole or not there at all: a kill halfway leaves only the part.
        val part = File(file.path + PART_EXTENSION)
        val mix = Takes.mixFile(context, uri)
        try {
            decode(context, Uri.parse(note.backing), part) { timeUs ->
                timeUs <= (neededUs[uri] ?: Long.MAX_VALUE) && mix.exists()
            }
        } finally {
            // A discarded take's backing is not kept.
            if (!mix.exists()) part.delete()
        }
        check(mix.exists() && part.renameTo(file)) { "Could not keep $file" }
        return file
    }

    /**
     * Writes the overdub [uri] into [target], a WAV or an .m4a as [note] says: the WAV raw take [voice] and the
     * note's backing ([prepare]); a Music mode take's voice alone, raised ([raise]). Once [stopped], without the Stop
     * tap's end ([WavLayout.kept]). A backing that cannot be read leaves the voice alone. How long it is, in ms. Throws
     * when it could not; the voice is untouched. Blocking.
     */
    fun write(context: Context, uri: Uri, voice: File, note: MixNote, target: FileDescriptor, stopped: Boolean): Long =
        FileInputStream(voice).channel.use { from ->
            val layout = checkNotNull(readWavLayout(from)) { "No sound in $voice" }.kept(stopped)
            check(layout.frames > 0) { "No sound in $voice" }
            if (note.alone) {
                val gain = raise(chunkPeaks(from, layout))
                pour(from, layout, note, target, layout.channels) { chunk, out ->
                    for (i in 0 until chunk.frames * layout.channels) out[i] = chunk.samples.get(i) / 32768f * gain
                }
            } else {
                val mixer = mixer(context, uri, note, from, layout)
                pour(from, layout, note, target, mixer.channels, mixer::mix)
            }
            layout.durationMs
        }

    /** The overdub [uri]'s mixer: its backing, in step with the voice, each at its loudness ([balance]). */
    private fun mixer(context: Context, uri: Uri, note: MixNote, from: FileChannel, layout: WavLayout): Mixer {
        val backing = try {
            neededUs[uri] = layout.durationMs * 1000 + BACKING_SPARE_US
            map(prepare(context, uri, note), note.loop)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the backing ${note.backing}; the voice goes alone", e)
            null
        } finally {
            neededUs.remove(uri)
        }
        val clock = BackingClock(note.anchors, layout.sampleRate, backing?.rate ?: layout.sampleRate, note.volumes)
        val sampled = sample(from, layout)
        val bleeds = backing?.let { fitBleeds(sampled.spread(FIT_STRETCHES), layout.channels, it, clock) }.orEmpty()
        return Mixer(layout.channels, backing, clock, balance(sampled, layout.channels, backing, clock, bleeds), bleeds)
    }

    /**
     * Writes the voice into [target], a WAV or an .m4a as [note] says, in [channels], a chunk at a time as [mix] makes
     * it (-1..1), in one pass: [BATCH_CHUNKS] at once mixed on all cores, then written in order.
     */
    private fun pour(
        from: FileChannel,
        layout: WavLayout,
        note: MixNote,
        target: FileDescriptor,
        channels: Int,
        mix: (Chunk, FloatArray) -> Unit,
    ) {
        val sink = if (note.wav) WavSink(target, layout, channels) else AacSink(target, layout.sampleRate, channels)
        sink.use {
            val batch = ArrayList<Chunk>(BATCH_CHUNKS)
            chunks(from, layout, every = 1) { chunk ->
                batch += chunk
                if (batch.size == BATCH_CHUNKS) it.pourIn(batch, channels, mix)
            }
            it.pourIn(batch, channels, mix)
            it.finish()
        }
    }

    /** Writes [batch] as [mix] makes it, mixed on all cores ([onCores]), in order; then empties it. */
    private fun Sink.pourIn(batch: MutableList<Chunk>, channels: Int, mix: (Chunk, FloatArray) -> Unit) {
        val mixed = batch.onCores { chunk ->
            val out = FloatArray(chunk.frames * channels).also { mix(chunk, it) }
            ShortArray(out.size) { mixSample(out[it]) }
        }
        for (samples in mixed) write(samples, samples.size)
        batch.clear()
    }

    /** Each chunk's loudest sample, 0..1: the voice read whole, so not one peak is missed. */
    private fun chunkPeaks(from: FileChannel, layout: WavLayout): FloatArray {
        val peaks = FloatArray(((layout.frames + MIX_FRAMES - 1) / MIX_FRAMES).toInt())
        var at = 0
        chunks(from, layout, every = 1) { chunk ->
            var peak = 0
            while (chunk.samples.hasRemaining()) peak = maxOf(peak, abs(chunk.samples.get().toInt()))
            peaks[at++] = peak / 32768f
        }
        return peaks
    }

    /** Up to [SAMPLED_CHUNKS] chunks of the voice, spread over it, kept: all the mix is worked out from. */
    private fun sample(voice: FileChannel, layout: WavLayout): List<Chunk> {
        val count = (layout.frames + MIX_FRAMES - 1) / MIX_FRAMES
        val kept = mutableListOf<Chunk>()
        chunks(voice, layout, every = ((count + SAMPLED_CHUNKS - 1) / SAMPLED_CHUNKS).toInt()) { kept += it }
        return kept
    }

    /** The speaker's copy in each channel of the voice ([fitBleed]), from [chunks] of it. */
    private fun fitBleeds(chunks: List<Chunk>, channels: Int, backing: Backing, clock: BackingClock): List<Bleed?> =
        (0 until channels).toList().onCores { c ->
            fitBleed(
                chunks.map { chunk ->
                    val voice = FloatArray(chunk.frames) { chunk.samples.get(it * channels + c) / 32768f }
                    Stretch(voice, backing.reference(clock, chunk.first, chunk.frames))
                },
            )
        }

    /** Reads the voice a chunk at a time, every [every]th one only, handing each, its own to keep, to [onChunk]. */
    private inline fun chunks(voice: FileChannel, layout: WavLayout, every: Int, onChunk: (Chunk) -> Unit) {
        var frame = 0L
        var chunk = 0
        while (frame < layout.frames) {
            val frames = minOf(MIX_FRAMES.toLong(), layout.frames - frame).toInt()
            if (chunk++ % every == 0) {
                val bytes = ByteBuffer.allocate(frames * layout.frameBytes).order(ByteOrder.LITTLE_ENDIAN)
                while (bytes.hasRemaining()) {
                    check(voice.read(bytes, layout.dataStart + frame * layout.frameBytes + bytes.position()) > 0) {
                        "The voice ended early"
                    }
                }
                bytes.flip()
                onChunk(Chunk(frame, frames, bytes.asShortBuffer()))
            }
            frame += frames
        }
    }

    /** Decodes [uri] into the WAV [to], whole or until [more] says no at a piece's time (µs). Throws if it cannot. */
    private fun decode(context: Context, uri: Uri, to: File, more: (Long) -> Boolean) {
        FileOutputStream(to).buffered(Recordings.RAW_READ_BYTES).use { out ->
            var started = false
            decodeAudio(context, uri, stride = { 1 }) { timeUs, samples, format ->
                if (!started) {
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    out.write(wavHeader(rate, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), 0))
                    started = true
                }
                val bytes = ByteBuffer.allocate(samples.remaining() * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(samples)
                out.write(bytes.array())
                more(timeUs)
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

    /** Into an .m4a: AAC at Music mode's bitrate, so the backing loses as little as a second encoding can. */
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
                    setInteger(MediaFormat.KEY_BIT_RATE, MUSIC_BIT_RATE_PER_CHANNEL * channels)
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
                val index = input()
                val buffer = codec.getInputBuffer(index)!!.order(ByteOrder.nativeOrder())
                val n = minOf(count - done, buffer.remaining() / 2 / channels * channels)
                buffer.asShortBuffer().put(samples, done, n)
                codec.queueInputBuffer(index, 0, n * 2, timeUs(), 0)
                frames += n / channels
                done += n
            }
        }

        override fun finish() {
            codec.queueInputBuffer(input(), 0, 0, timeUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            unlessStalled("The encoder never finished") { drain(wait = true).takeIf { it } }
            muxer.stop()
        }

        /**
         * A free input buffer. What the encoder made is handed on first: an encoder with nowhere to put its sound takes
         * nothing more, and a wait for room could run its full [DECODE_WAIT_US]. Throws should it stall.
         */
        private fun input(): Int = unlessStalled("The encoder stopped taking sound") {
            drain(wait = false)
            codec.dequeueInputBuffer(DECODE_WAIT_US).takeIf { it >= 0 }
        }

        /** Tries [step] until it answers; throws [stalled] once the encoder has gone [ENCODER_STALL_MS] without. */
        private inline fun <T : Any> unlessStalled(stalled: String, step: () -> T?): T {
            val until = SystemClock.elapsedRealtime() + ENCODER_STALL_MS
            while (true) {
                step()?.let { return it }
                check(SystemClock.elapsedRealtime() < until) { stalled }
            }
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
