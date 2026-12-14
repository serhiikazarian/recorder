package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Frames mixed at a time. */
private const val MIX_FRAMES = 4_096

/** Chunks mixed at once, spread over the phone's cores, while the batch before is written: some 2.7 s of sound. */
private const val BATCH_CHUNKS = 32

/** The most of a decoded backing that is mixed: what one mapping of a file reaches, some 3 hours of stereo. */
private const val MAX_BACKING_BYTES = Int.MAX_VALUE.toLong()

/** At most how many chunks of the voice the mix is worked out from: some 11 s, spread over the take. */
private const val SAMPLED_CHUNKS = 128

/** Of those, at most how many the speaker's copy in it is worked out from: some 1 s... */
private const val FIT_STRETCHES = 12

/** ...how late it came looked for in, over the whole take: the costliest step, and a few find it... */
private const val LAG_STRETCHES = 4

/** ...and in each run of it between pauses, near the whole take's, so a run heard off is put right. */
private const val RUN_STRETCHES = 2

/** Of the chunks sampled, at most how many an instrument's room echo is worked out from ([Echo]): some 5 s. */
private const val ECHO_CHUNKS = 64

/** How many stretches of the part, spread over it, are listened to for a voice ([Hearing.played], [sung])... */
private const val LISTEN_STRETCHES = 3

/** ...each this many chunks long, some 3 s. */
private const val LISTEN_CHUNKS = 36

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
     * note's backing ([prepare]); a Music mode take's voice alone, raised ([raise]). As much of it as the take's
     * [end] keeps ([WavLayout.kept]). A backing that is gone leaves the voice alone. How long it is, in ms.
     * Throws when it could not; the voice is untouched. Blocking.
     */
    fun write(context: Context, uri: Uri, voice: File, note: MixNote, target: FileDescriptor, end: TakeEnd): Long =
        FileInputStream(voice).channel.use { from ->
            val layout = checkNotNull(readWavLayout(from)) { "No sound in $voice" }.kept(end)
            check(layout.frames > 0) { "No sound in $voice" }
            if (note.alone) {
                pour(from, layout, note, target, layout.channels, raised(raise(chunkPeaks(from, layout))))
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
            // Only a song confirmed gone leaves the voice alone; one that cannot be read right now (storage still
            // mounting) fails the save, tried again later with the voice kept, and after a few starts saved plain.
            if (Recordings.exists(context, Uri.parse(note.backing)) != false) throw e
            Log.w(TAG, "The backing ${note.backing} is gone; the voice goes alone", e)
            null
        } finally {
            neededUs.remove(uri)
        }
        val told = BackingClock(note.anchors, layout.sampleRate, backing?.rate ?: layout.sampleRate, note.volumes)
        val sampled = sample(from, layout)
        val heard = backing?.let { heardClock(sampled, layout.channels, it, told) }
        val clock = heard ?: told
        val bleeds =
            if (backing != null && heard != null) fitBleeds(sampled, layout.channels, backing, heard) else emptyList()
        val part = Mixer(layout.channels, backing, clock, 1f to 0f, bleeds)
        // What YAMNet hears in the part and in the song under it; how played the part is (0 sung, 1 played), by its
        // pitch ([sung]) without YAMNet; and so its lead over the song ([Lead]).
        val stretches = if (backing != null) listen(from, layout, part) else emptyList()
        val song = part.backingAlone?.let { listen(from, layout, it) }
        val hearings = song?.let { Yamnet.hear(context, layout.sampleRate, part = stretches, song = it) }
        val sungByPitch = { sung(stretches, layout.sampleRate) }
        val played = hearings?.first?.played(sungByPitch) ?: if (sungByPitch()) 0f else 1f
        val lead = Lead.of(played, part = hearings?.first, song = hearings?.second)
        android.util.Log.i(TAG, "The part's $lead (played: 0 sung, 1 played)")
        // Over the speaker the part loses the song's room echo as much as it is played: a sung part stays as it was
        // (Serj: "vocal ratio is okay now in overdub").
        val cleaned = if (played == 0f || bleeds.isEmpty()) part else part.withEcho(sampled.spread(ECHO_CHUNKS), played)
        return cleaned.at(balance(sampled, cleaned, lead))
    }

    /**
     * [LISTEN_STRETCHES] stretches of the part as [part] makes it, spread over the voice, each its channels as one:
     * every chunk mixed on its own, so on all cores.
     */
    private fun listen(from: FileChannel, layout: WavLayout, part: Mixer): List<FloatArray> {
        val count = ((layout.frames + MIX_FRAMES - 1) / MIX_FRAMES).toInt()
        val firsts = (1..LISTEN_STRETCHES).map { it * count / (LISTEN_STRETCHES + 1) - LISTEN_CHUNKS / 2 }
        val channels = part.channels
        return firsts.map { it.coerceAtLeast(0) }.distinct().map { first ->
            val stretch = ArrayList<Chunk>(LISTEN_CHUNKS)
            chunks(from, layout, every = 1, first, last = first + LISTEN_CHUNKS) { stretch += it }
            joined(
                stretch.onCores { chunk ->
                    val out = FloatArray(chunk.frames * channels).also { part.mix(chunk, it) }
                    FloatArray(chunk.frames) { f ->
                        var sum = 0f
                        for (c in 0 until channels) sum += out[f * channels + c]
                        sum / channels
                    }
                },
            )
        }
    }

    /**
     * [clock] with the backing put where the voice heard it ([BackingClock.heard]), run by run: as late as the
     * speaker's copy in it came ([echoLag]), measured over the take, then in each run near that. Null with no copy
     * (headphones): the clock stands.
     */
    private fun heardClock(sampled: List<Chunk>, channels: Int, backing: Backing, clock: BackingClock): BackingClock? {
        val stretch = { chunk: Chunk -> Stretch(chunk.mono(channels), backing.around(chunk, clock)) }
        val whole = echoLag(sampled.spread(LAG_STRETCHES).map(stretch)) ?: return null
        val runs = clock.runs
        val lags = runs.indices.toList().onCores { r ->
            val run = sampled.filter { it.first >= runs[r] && it.first < runs.getOrElse(r + 1) { Long.MAX_VALUE } }
            val own = run.takeIf { runs.size > 1 && it.isNotEmpty() }?.spread(RUN_STRETCHES)?.map(stretch)
            own?.let { echoLag(it, whole) } ?: whole
        }
        android.util.Log.i(TAG, "The speaker's copy came ${lags.map { -it }} frames late, run by run")
        return clock.heard(lags)
    }

    /** A Music mode take's voice, raised by [gain]: what [pour] writes of it. */
    private fun raised(gain: Float): (Chunk, FloatArray) -> Unit = { chunk, out ->
        for (i in out.indices) out[i] = chunk.samples.get(i) / 32768f * gain
    }

    /** Writes the voice into [target], a WAV or an .m4a as [note] says, in [channels], as [mix] makes it (-1..1). */
    private fun pour(
        from: FileChannel,
        layout: WavLayout,
        note: MixNote,
        target: FileDescriptor,
        channels: Int,
        mix: (Chunk, FloatArray) -> Unit,
    ) {
        openSink(note.wav, target, layout, channels).use {
            it.pourChunks(from, layout, channels, first = 0, mix)
            it.finish()
        }
    }

    private fun openSink(wav: Boolean, target: FileDescriptor, layout: WavLayout, channels: Int): Sink =
        if (wav) WavSink(target, layout, channels) else AacSink(target, layout.sampleRate, channels)

    /**
     * Writes the voice's chunks from the [first] on, in [channels], as [mix] makes them: [BATCH_CHUNKS] at once mixed
     * on all cores while the batch before them is written, so the mixing and the encoder work at the same time.
     */
    private fun Sink.pourChunks(
        from: FileChannel,
        layout: WavLayout,
        channels: Int,
        first: Int,
        mix: (Chunk, FloatArray) -> Unit,
    ) {
        var mixing = CompletableFuture.completedFuture(emptyList<ShortArray>())
        var batch = ArrayList<Chunk>(BATCH_CHUNKS)
        chunks(from, layout, every = 1, first) { chunk ->
            batch += chunk
            if (batch.size == BATCH_CHUNKS) {
                val ready = mixing
                mixing = mixLater(batch, channels, mix)
                batch = ArrayList(BATCH_CHUNKS)
                writeAll(ready.join())
            }
        }
        writeAll(mixing.join())
        writeAll(mixLater(batch, channels, mix).join())
    }

    /** [batch] as [mix] makes it, mixed on all cores ([onCores]) in the background. */
    private fun mixLater(batch: List<Chunk>, channels: Int, mix: (Chunk, FloatArray) -> Unit) =
        CompletableFuture.supplyAsync {
            batch.onCores { chunk ->
                val out = FloatArray(chunk.frames * channels).also { mix(chunk, it) }
                ShortArray(out.size) { mixSample(out[it]) }
            }
        }

    private fun Sink.writeAll(mixed: List<ShortArray>) {
        for (samples in mixed) write(samples, samples.size)
    }

    /** Each chunk's loudest sample from the [first] on, 0..1: the voice read whole, so not one peak is missed. */
    private fun chunkPeaks(from: FileChannel, layout: WavLayout, first: Int = 0): FloatArray {
        val peaks = FloatArray(((layout.frames + MIX_FRAMES - 1) / MIX_FRAMES).toInt() - first)
        var at = 0
        chunks(from, layout, every = 1, first) { chunk ->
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

    /** The speaker's copy in each channel of the voice ([fitBleed]), from [sampled] chunks, heard as [clock] says. */
    private fun fitBleeds(sampled: List<Chunk>, channels: Int, backing: Backing, clock: BackingClock): List<Bleed> {
        val chunks = sampled.spread(FIT_STRETCHES)
        return (0 until channels).toList().onCores { c ->
            val stretches = chunks.map { chunk ->
                val voice = FloatArray(chunk.frames) { chunk.samples.get(it * channels + c) / 32768f }
                Stretch(voice, backing.around(chunk, clock))
            }
            fitBleed(stretches, lag = 0)
        }
    }

    /** What the speaker played under [chunk] by [clock], [BLEED_MARGIN] longer each end ([Stretch]). */
    private fun Backing.around(chunk: Chunk, clock: BackingClock) =
        reference(clock, chunk.first - BLEED_MARGIN, chunk.frames + 2 * BLEED_MARGIN)

    /** [this] chunk's channels as one, -1..1. */
    private fun Chunk.mono(channels: Int) = FloatArray(frames) { f ->
        var sum = 0
        for (c in 0 until channels) sum += samples.get(f * channels + c)
        sum / 32768f / channels
    }

    /**
     * Reads the voice a chunk at a time from the [first] on, before the [last], every [every]th one only, handing each,
     * its own to keep, to [onChunk]: with [ECHO_MARGIN] more each end ([Chunk.around]).
     */
    private inline fun chunks(
        voice: FileChannel,
        layout: WavLayout,
        every: Int,
        first: Int = 0,
        last: Int = Int.MAX_VALUE,
        onChunk: (Chunk) -> Unit,
    ) {
        var frame = first.toLong() * MIX_FRAMES
        var chunk = first
        while (frame < layout.frames && chunk < last) {
            val frames = minOf(MIX_FRAMES.toLong(), layout.frames - frame).toInt()
            if (chunk++ % every == 0) onChunk(readChunk(voice, layout, frame, frames))
            frame += frames
        }
    }

    /** The voice's [frames] from [frame] on, and around them [ECHO_MARGIN] more each end, silence past its ends. */
    private fun readChunk(voice: FileChannel, layout: WavLayout, frame: Long, frames: Int): Chunk {
        val start = frame - ECHO_MARGIN
        val bytes = ByteBuffer.allocate((frames + 2 * ECHO_MARGIN) * layout.frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        bytes.limit(((minOf(frame + frames + ECHO_MARGIN, layout.frames) - start) * layout.frameBytes).toInt())
        bytes.position(((maxOf(start, 0) - start) * layout.frameBytes).toInt())
        while (bytes.hasRemaining()) {
            check(voice.read(bytes, layout.dataStart + start * layout.frameBytes + bytes.position()) > 0) {
                "The voice ended early"
            }
        }
        bytes.clear()
        val around = bytes.asShortBuffer()
        val own = around.duplicate()
        own.position(ECHO_MARGIN * layout.channels)
        own.limit((ECHO_MARGIN + frames) * layout.channels)
        return Chunk(frame, frames, own.slice(), around)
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

    /**
     * A Music mode take written while it records ([SaveAhead]) into [target], a WAV or an .m4a as [wav] says, raised by
     * the gain its loudness so far asks ([raise]). Begun again whenever that gain moves further than [levelsAgree]
     * allows; at Stop, kept only if the gain the whole take asks agrees with it, else the take is written whole
     * ([write]). One thread at a time.
     */
    internal class RaiseAhead(
        private val from: FileChannel,
        private val target: FileDescriptor,
        private val wav: Boolean,
    ) : Closeable {
        private var peaks = FloatArray(0)
        private var gain = 0f
        private var sink: Sink? = null
        private var poured = 0

        /** Bytes of the voice in the file so far. */
        @Volatile var consumed = 0L
            private set

        /** Writes the voice's chunks that lie whole within its first [frames], which Stop keeps whatever comes. */
        fun catchUp(layout: WavLayout, frames: Long) {
            val whole = layout.copy(dataBytes = frames / MIX_FRAMES * MIX_FRAMES * layout.frameBytes)
            peaks += chunkPeaks(from, whole, first = peaks.size)
            if (peaks.isEmpty()) return
            val asked = raise(peaks)
            if (sink == null || !levelsAgree(gain, asked)) begin(whole, asked)
            pourTo(whole)
        }

        /** Writes the rest of the stopped take [layout]; how long it is in ms, or null when its level moved too far. */
        fun finish(layout: WavLayout): Long? {
            peaks += chunkPeaks(from, layout, first = peaks.size)
            val sink = sink ?: return null
            if (!levelsAgree(gain, raise(peaks))) return null
            pourTo(layout)
            sink.finish()
            if (wav) setWavLength(target, layout)
            return layout.durationMs
        }

        /** Starts the file over, raised by [gain]. */
        private fun begin(layout: WavLayout, gain: Float) {
            close()
            Os.ftruncate(target, 0)
            Os.lseek(target, 0, OsConstants.SEEK_SET)
            sink = openSink(wav, target, layout, layout.channels)
            this.gain = gain
            poured = 0
            consumed = 0
        }

        private fun pourTo(layout: WavLayout) {
            val sink = sink ?: return
            sink.pourChunks(from, layout, layout.channels, first = poured, raised(gain))
            poured = ((layout.frames + MIX_FRAMES - 1) / MIX_FRAMES).toInt()
            consumed = poured.toLong() * MIX_FRAMES * layout.frameBytes
        }

        override fun close() {
            try {
                sink?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Could not close the file written ahead", e)
            }
            sink = null
        }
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
            // Each on its own: one that fails, as a muxer never stopped may, must not keep the other.
            runCatching { codec.release() }
            runCatching { muxer.release() }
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
