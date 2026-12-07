package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** How often a recording's file is brought up to date with its raw take while it records. */
private const val AHEAD_STEP_MS = 2_000L

/**
 * Writes a take's file from its raw take while it still records, so Stop has only the last seconds left to write
 * (Serj, 4.0, of a 1.5-hour take: "This is very long for saving"). The raw take stays the recording: what is
 * written ahead is a head start only. Should anything here fail, or the process die, the file is written whole from
 * the raw take, as before ([Takes.finishRecording], [settle]). A Music mode take is written ahead raised as far as its
 * loudness so far asks ([Mixdown.RaiseAhead]). Not for an overdub, whose mix needs the whole take, nor a take recorded
 * straight into its file.
 */
internal object SaveAhead {
    private const val TAG = "SaveAhead"
    private val takes = ConcurrentHashMap<Uri, Ahead>()

    /** Starts writing the recording [uri] ahead from its raw take, if it has one. Never stops a take. */
    fun start(context: Context, uri: Uri) {
        try {
            val wav = Takes.wavFile(context, uri)
            val raw = Takes.rawFile(context, uri)
            val mix = Mixdown.read(context, uri)
            if ((!wav.exists() && !raw.exists()) || mix?.alone == false) return
            val fd = context.contentResolver.openFileDescriptor(uri, "rwt") ?: return
            val writer = when {
                mix != null -> MusicWriter(wav, fd.fileDescriptor, mix.wav)
                wav.exists() -> WavWriter(wav, fd.fileDescriptor)
                else -> AacWriter(raw, fd.fileDescriptor)
            }
            takes[uri] = Ahead(fd, writer)
        } catch (e: Exception) {
            Log.w(TAG, "Not writing $uri ahead", e)
        }
    }

    /** How much of the raw take of [uri] is in its file already: that much less room is needed to finish it. */
    fun written(uri: Uri): Long = takes[uri]?.let { it.writer.consumed } ?: 0L

    /** Stops writing [uri] ahead, for a take discarded. Blocking: call off the main thread. */
    fun drop(uri: Uri) {
        val ahead = takes.remove(uri) ?: return
        ahead.halt()
        ahead.close()
    }

    /**
     * Writes the rest of the stopped take [uri] ([keptOnStop]) and [verify]s the file against the length it should
     * play. False when there was nothing written ahead or it did not work out: the caller then writes it whole.
     * Blocking: call off the main thread.
     */
    fun finish(uri: Uri, stopped: Boolean, verify: (FileDescriptor, Long) -> Unit): Boolean {
        val ahead = takes.remove(uri) ?: return false
        return try {
            if (!ahead.halt()) return false
            verify(ahead.fd.fileDescriptor, ahead.writer.finish(stopped))
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not finish $uri ahead; writing it whole", e)
            false
        } finally {
            ahead.close()
        }
    }

    /** One take written ahead, on a thread of its own, every [AHEAD_STEP_MS], until [halt]. */
    private class Ahead(val fd: ParcelFileDescriptor, val writer: Writer) : Closeable {
        private val stop = CountDownLatch(1)

        @Volatile private var failed = false
        private val worker = thread(name = "save-ahead", isDaemon = true) { work() }

        private fun work() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                while (!stop.await(AHEAD_STEP_MS, TimeUnit.MILLISECONDS)) writer.catchUp()
            } catch (e: Exception) {
                Log.w(TAG, "Stopped writing ahead", e)
                failed = true
            }
        }

        /** Stops writing ahead; true when what was written can be finished. */
        fun halt(): Boolean {
            stop.countDown()
            worker.join()
            return !failed
        }

        override fun close() {
            try {
                writer.close()
            } catch (e: Exception) {
                Log.w(TAG, "Could not close the writer", e)
            }
            fd.close()
        }
    }

    /** Writes a raw take into its recording's file, ahead and then to the end. One thread at a time. */
    private interface Writer : Closeable {
        /** Bytes of the raw take in the file so far. */
        val consumed: Long

        /** Writes what has come in since, all but what Stop could leave out ([aheadOfStop]). */
        fun catchUp()

        /** Writes the rest that the stopped take keeps; how long the file then plays, in milliseconds. */
        fun finish(stopped: Boolean): Long
    }

    /**
     * An .m4a from a raw take of AAC frames: the frames copied as they are, as [Takes] writes it whole, frame by frame
     * as each comes in whole. Ends where [readAdts] would: at a frame that is not one, or not of the first's format.
     */
    private class AacWriter(raw: File, private val target: FileDescriptor) : Writer {
        private val from = FileInputStream(raw).channel
        private val head = ByteBuffer.allocate(ADTS_HEADER_BYTES)
        private val sound = ByteBuffer.allocate(ADTS_MAX_FRAME)
        private val info = MediaCodec.BufferInfo()
        private var muxer: MediaMuxer? = null
        private var track = 0
        private var format: AdtsFormat? = null

        /** The whole frames found and not yet written: where each one's sound starts, and how long it is. */
        private val found = ArrayDeque<Pair<Long, Int>>()
        private var scanned = 0L
        private var frames = 0L
        private var written = 0L
        private var ended = false

        @Volatile override var consumed = 0L
            private set

        override fun catchUp() {
            scan()
            val format = format ?: return
            writeUpTo(aheadOfStop(frames, format.perSecond()))
        }

        override fun finish(stopped: Boolean): Long {
            scan()
            val format = checkNotNull(format) { "No sound in the raw take" }
            val kept = if (stopped) keptOnStop(frames, format.perSecond()) else frames
            writeUpTo(kept)
            checkNotNull(muxer).stop()
            return format.timeUs(kept) / 1000
        }

        /** Finds the frames that have come in whole since the last look. */
        private fun scan() {
            while (!ended) {
                val size = from.size()
                if (scanned + ADTS_HEADER_BYTES > size) return
                head.clear()
                while (head.hasRemaining() && from.read(head, scanned + head.position()) > 0) Unit
                val header = adtsHeader(head.array())
                if (header == null || (format != null && header.format != format)) {
                    ended = true
                    return
                }
                val soundAt = scanned + ADTS_HEADER_BYTES + header.checksumBytes
                if (soundAt + header.soundBytes > size) return
                format = header.format
                found.addLast(soundAt to header.soundBytes)
                scanned = soundAt + header.soundBytes
                frames++
            }
        }

        private fun writeUpTo(limit: Long) {
            val format = format ?: return
            while (written < limit) {
                val (at, bytes) = found.removeFirstOrNull() ?: return
                sound.clear().limit(bytes)
                while (sound.hasRemaining() && from.read(sound, at + sound.position()) > 0) Unit
                sound.flip()
                val out = muxer ?: MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
                    muxer = it
                    track = it.addTrack(format.mediaFormat())
                    it.start()
                }
                info.set(0, bytes, format.timeUs(written++), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                out.writeSampleData(track, sound, info)
                consumed = at + bytes
            }
        }

        private fun AdtsFormat.perSecond() = sampleRate.toDouble() / SAMPLES_PER_AAC_FRAME

        override fun close() {
            muxer?.release()
            from.close()
        }
    }

    /** A WAV from a WAV raw take: its sound copied as it is, under a header set to its length at the end. */
    private class WavWriter(raw: File, target: FileDescriptor) : Writer {
        private val from = FileInputStream(raw).channel
        private val out = FileOutputStream(target)
        private var started = false

        @Volatile override var consumed = 0L
            private set

        override fun catchUp() {
            val layout = readWavLayout(from) ?: return
            copy(layout, aheadOfStop(layout.frames, layout.sampleRate.toDouble()) * layout.frameBytes)
        }

        override fun finish(stopped: Boolean): Long {
            val layout = checkNotNull(readWavLayout(from)) { "No sound in the raw take" }.kept(stopped)
            check(layout.frames > 0) { "No sound in the raw take" }
            copy(layout, layout.dataBytes)
            out.channel.write(ByteBuffer.wrap(wavHeader(layout.sampleRate, layout.channels, layout.dataBytes)), 0)
            return layout.durationMs
        }

        /** Copies the sound up to [bytes] in, after the header, which says no length until [finish]. */
        private fun copy(layout: WavLayout, bytes: Long) {
            if (!started) {
                out.write(wavHeader(layout.sampleRate, layout.channels, 0))
                started = true
            }
            if (bytes <= consumed) return
            Recordings.copyRange(from, layout.dataStart + consumed, bytes - consumed, out)
            consumed = bytes
        }

        // Not the output: its descriptor is the caller's, which closes it.
        override fun close() = from.close()
    }

    /** A Music mode take from its WAV raw take: raised, into a WAV or an .m4a as [wav] says ([Mixdown.RaiseAhead]). */
    private class MusicWriter(voice: File, target: FileDescriptor, wav: Boolean) : Writer {
        private val from = FileInputStream(voice).channel
        private val raising = Mixdown.RaiseAhead(from, target, wav)

        override val consumed get() = raising.consumed

        override fun catchUp() {
            val layout = readWavLayout(from) ?: return
            raising.catchUp(layout, aheadOfStop(layout.frames, layout.sampleRate.toDouble()))
        }

        override fun finish(stopped: Boolean): Long {
            val layout = checkNotNull(readWavLayout(from)) { "No sound in the raw take" }.kept(stopped)
            check(layout.frames > 0) { "No sound in the raw take" }
            return checkNotNull(raising.finish(layout)) { "Its level moved too far: written whole" }
        }

        override fun close() {
            raising.close()
            from.close()
        }
    }
}
