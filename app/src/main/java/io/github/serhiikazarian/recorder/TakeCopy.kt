package io.github.serhiikazarian.recorder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/*
 * A raw take's sound copied as it is into its recording's file, never re-encoded: by [Takes] writing it whole after
 * Stop, and by [SaveAhead] writing it while it records. One writer each for the two kinds of raw take.
 */

/** What an .m4a's writer needs to know about a raw take's sound. */
internal fun AdtsFormat.mediaFormat(): MediaFormat =
    MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(config()))
    }

/** An .m4a at [target] from a raw take's AAC frames ([AdtsFrames]), one at a time, opened at the first. */
internal class M4aCopy(private val target: FileDescriptor) : Closeable {
    private val sound = ByteBuffer.allocate(ADTS_MAX_FRAME)
    private val info = MediaCodec.BufferInfo()
    private var muxer: MediaMuxer? = null
    private var track = 0

    /** Frames copied so far. */
    var written = 0L
        private set

    /** Copies the frame of [format] whose sound is [bytes] long at [at] in [from]. A short read throws. */
    fun copy(from: FileChannel, format: AdtsFormat, at: Long, bytes: Int) {
        sound.clear()
        sound.limit(bytes)
        from.readFully(sound, at)
        sound.flip()
        val out = muxer ?: MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
            muxer = it
            track = it.addTrack(format.mediaFormat())
            it.start()
        }
        info.set(0, bytes, format.timeUs(written++), MediaCodec.BUFFER_FLAG_KEY_FRAME)
        out.writeSampleData(track, sound, info)
    }

    /** Writes the index, so the file plays; nothing to do when no frame was copied. */
    fun finish() {
        muxer?.stop()
    }

    override fun close() {
        // A muxer never stopped may throw here: the error that left it so is the one that counts.
        runCatching { muxer?.release() }
    }
}

/** A WAV at [target] from the WAV raw take [from]: a header, then its sound, the length set at the end. */
internal class WavCopy(private val from: FileChannel, private val target: FileDescriptor) {
    // Not closed: the descriptor is the caller's.
    private val out = FileOutputStream(target)
    private var started = false

    /** Bytes of sound copied so far. */
    @Volatile var copied = 0L
        private set

    /** Copies the sound of [layout] up to [bytes] in, under a header that says no length until [finish]. */
    fun copyUpTo(layout: WavLayout, bytes: Long) {
        if (!started) {
            out.write(wavHeader(layout.sampleRate, layout.channels, 0))
            started = true
        }
        if (bytes <= copied) return
        Recordings.copyRange(from, layout.dataStart + copied, bytes - copied, out)
        copied = bytes
    }

    /** Copies the rest of [layout], and sets the header to its length. */
    fun finish(layout: WavLayout) {
        copyUpTo(layout, layout.dataBytes)
        setWavLength(target, layout)
    }
}

/** Sets the header at the start of the WAV [target] to the length of [layout]. */
internal fun setWavLength(target: FileDescriptor, layout: WavLayout) {
    val header = wavHeader(layout.sampleRate, layout.channels, layout.dataBytes)
    FileOutputStream(target).channel.write(ByteBuffer.wrap(header), 0)
}
