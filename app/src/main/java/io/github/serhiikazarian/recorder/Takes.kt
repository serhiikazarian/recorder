package io.github.serhiikazarian.recorder

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How a stopped recording ended up ([Takes.finishRecording]). */
enum class Saved {
    /** Written out and in the list. */
    YES,

    /** No sound was captured, so nothing was kept. */
    NOTHING,

    /** Could not be finished now; its sound is kept, and the next start finishes it. */
    LATER,
}

/**
 * A take's life after the recorder: its raw take, written out into the recording's file after Stop, and the
 * journal that finishes or removes whatever a dying process left owed (see Recovery.kt).
 */
object Takes {
    private const val TAG = "Takes"

    /** 1.81 and before: the one recording in progress; read once, then replaced by [KEY_OPS]. */
    private const val KEY_IN_PROGRESS = "in_progress"
    private const val KEY_OPS = "ops"

    /** A raw take is AAC frames with a header each (ADTS). */
    private const val RAW_EXTENSION = ".aac"

    /** An overdub's note ([MixNote]), and its backing while decoded for the mix ([Mixdown]). */
    private const val MIX_EXTENSION = ".mix"
    private const val BACKING_EXTENSION = ".backing"

    /** How far a file written from a raw take may differ in length from what its frames add up to: this... */
    private const val LENGTH_SLACK_MS = 1_000L

    /** ...plus this share of the length: one fiftieth. */
    private const val LENGTH_SLACK_SHARE = 50

    /** How often finishing a stopped recording is tried again before it is left for the next start. */
    private const val FINISH_RETRIES = 3

    /** How long between those tries. */
    private const val FINISH_RETRY_MS = 2_000L

    /**
     * What is owed to each recording file should the process die (see [Step]): one entry per file, so
     * a new recording never pushes out an older one still unfinished. Saved with commit(), whose
     * answer says whether the entry reached the disk.
     */
    private fun journal(context: Context): Journal = synchronized(this) {
        journalInstance ?: run {
            val prefs = Recordings.prefs(context)
            Journal(
                // 1.81 and before kept a single recording in progress.
                load = {
                    prefs.getString(KEY_OPS, null) ?: prefs.getString(KEY_IN_PROGRESS, null)?.let { "RECORDING $it" }
                },
                save = { text ->
                    val edit = prefs.edit().remove(KEY_IN_PROGRESS)
                    if (text == null) edit.remove(KEY_OPS) else edit.putString(KEY_OPS, text)
                    edit.commit()
                },
            ).also { journalInstance = it }
        }
    }

    private var journalInstance: Journal? = null

    /**
     * Notes the file about to be recorded into, so it is dealt with if the process dies mid-recording.
     * False when the note did not reach the disk: then recording should not start.
     */
    fun rememberInProgress(context: Context, uri: Uri): Boolean = journal(context).set(uri.toString(), Step.RECORDING)

    /**
     * A recording that has stopped: its file is written out from its raw take and marked finished, so it shows
     * up everywhere. In the background, as a long take needs a while; [onDone] hears how it ended. Should it not
     * work out, it is tried again a few times, and failing that on the next start: the sound stays in the raw
     * take until its file is published. [stopped], whether the recorder stopped properly, matters only to a
     * recording without a raw take ([settle]).
     */
    fun finishRecording(context: Context, uri: Uri, lengthMs: Long, stopped: Boolean, onDone: (Saved) -> Unit): Job {
        val app = context.applicationContext
        val journal = journal(app)
        // Should this not stick, the RECORDING entry still gets the file finished on the next start.
        if (stopped && !journal.set(uri.toString(), Step.PUBLISH)) Log.w(TAG, "Could not note $uri as stopped")
        val step = if (stopped) Step.PUBLISH else Step.RECORDING
        return appScope.launch {
            val file = fileOps(app, uri)
            val card = launch { Recordings.listAsSaving(app, uri, lengthMs) }
            file.onProgress = { done -> Recordings.noteSaving(uri, done) }
            var settled = settle(step, file)
            repeat(FINISH_RETRIES) {
                if (!settled) {
                    delay(FINISH_RETRY_MS)
                    settled = settle(step, file)
                }
            }
            // Published by now, if it could be: whoever shows its card reads the list again and finds it there.
            card.cancelAndJoin()
            Recordings.doneSaving(uri)
            if (settled) journal.clear(uri.toString())
            onDone(
                when {
                    !settled -> Saved.LATER
                    Recordings.isPending(app, file.target) == false -> Saved.YES
                    else -> Saved.NOTHING
                },
            )
        }
    }

    /**
     * Removes a recording that was discarded or captured nothing. Noted first, so a process that
     * dies before the file is gone still removes it on the next start rather than bringing it back.
     * The note is crossed out only once the file is confirmed gone.
     */
    fun discard(context: Context, uri: Uri) {
        val journal = journal(context)
        noteDiscard(context, uri)
        val app = context.applicationContext
        appScope.launch {
            if (settle(Step.DELETE, fileOps(app, uri))) journal.clear(uri.toString())
        }
    }

    /** The first half of [discard], for a file still being written: it is removed later, whatever happens. */
    fun noteDiscard(context: Context, uri: Uri) {
        if (!journal(context).set(uri.toString(), Step.DELETE)) Log.w(TAG, "Could not note $uri as discarded")
    }

    /**
     * Every file still owed something from an earlier run. Only meaningful in a fresh process, read
     * before it starts recording.
     */
    internal fun unfinished(context: Context): Map<Uri, Step> = journal(context).all().mapKeys { Uri.parse(it.key) }

    /**
     * Finishes what [step] says is owed to [uri], left by a process that died (see [settle]). A take cut off
     * mid-recording is written out from its raw take, up to its last whole frame, and published. Anything that
     * cannot be told for certain right now (storage still mounting after a reboot) stays noted for the next
     * start. Blocking: call off the main thread.
     */
    internal fun settleUnfinished(context: Context, uri: Uri, step: Step) {
        if (settle(step, fileOps(context, uri))) {
            journal(context).clear(uri.toString())
        } else {
            Log.w(TAG, "Left $uri (${step.name}) for the next start")
        }
    }

    private fun fileOps(context: Context, uri: Uri) = object : FileOps {
        val raw = rawFile(context, uri)
        val wav = wavFile(context, uri)

        /** Where the recording ends up: [uri], or a new file should Android have removed that one meanwhile. */
        var target = uri

        /** Hears how far [build] has got, 0 to 1. */
        var onProgress: (Float) -> Unit = {}

        override fun raw() = if (wav.exists()) wavState(wav) else rawState(raw)

        override fun build(): Boolean {
            val pending = Recordings.isPending(context, target)
            // Already a saved recording, perhaps trimmed since: never written over.
            if (pending == false) return true
            val mix = try {
                Mixdown.read(context, uri)
            } catch (e: IOException) {
                return false
            }
            if (pending == null) {
                if (Recordings.exists(context, target) != false) return false
                // Android removes an unfinished file after a week. The take gets a new one, named by when it ended.
                val endedAt = (if (wav.exists()) wav else raw).lastModified()
                target = try {
                    Recordings.insertPending(context, Recordings.takeName(endedAt), mix?.wav ?: wav.exists())
                } catch (e: RuntimeException) {
                    return false
                }
            }
            return try {
                when {
                    mix != null -> writeFromMix(context, wav, mix, backingFile(context, uri), target, onProgress)
                    wav.exists() -> writeFromWav(context, wav, target, onProgress)
                    else -> writeFromRaw(context, raw, target, onProgress)
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not write $target from its raw take", e)
                false
            }
        }

        override fun dropRaw() = listOf(raw, wav, mixFile(context, uri), backingFile(context, uri)).all {
            it.delete() || !it.exists()
        }

        override fun look() = Recordings.look(context, target)

        override fun exists() = Recordings.exists(context, uri)

        override fun publish() = Recordings.publish(context, target)

        override fun delete() = Recordings.delete(context, uri)
    }

    /**
     * The raw take of the recording [uri]: its sound as it comes in while recording, in the app's own storage,
     * in a form that is whole at every moment (see Adts.kt). Named by the recording's id; it goes once the
     * recording's file has been written out from it and published.
     */
    fun rawFile(context: Context, uri: Uri): File = File(takesDir(context), uri.lastPathSegment + RAW_EXTENSION)

    /** A WAV take's raw take ([WavTake]): a WAV whose header does not yet say how long it is. Named as [rawFile]. */
    fun wavFile(context: Context, uri: Uri): File =
        File(takesDir(context), uri.lastPathSegment + Recordings.WAV_EXTENSION)

    /** An overdub's note, beside its voice ([MixNote]). Named as [rawFile]. */
    fun mixFile(context: Context, uri: Uri): File = File(takesDir(context), uri.lastPathSegment + MIX_EXTENSION)

    /** An overdub's backing, decoded for the while its mix is written ([Mixdown]). Named as [rawFile]. */
    private fun backingFile(context: Context, uri: Uri): File =
        File(takesDir(context), uri.lastPathSegment + BACKING_EXTENSION)

    private fun takesDir(context: Context) = File(context.filesDir, "takes").apply { mkdirs() }

    private fun rawState(raw: File): RawState = when {
        !raw.exists() -> RawState.NONE
        else -> try {
            if (raw.inputStream().use(::hasAdtsFrame)) RawState.SOUND else RawState.EMPTY
        } catch (e: IOException) {
            // There, but out of reach right now: taken for sound, so nothing is removed and it is tried later.
            RawState.SOUND
        }
    }

    /** What a WAV raw take holds: sound once it has a whole frame after its header. */
    private fun wavState(wav: File): RawState = try {
        val layout = FileInputStream(wav).channel.use(::readWavLayout)
        if (layout != null && layout.frames > 0) RawState.SOUND else RawState.EMPTY
    } catch (e: IOException) {
        // There, but out of reach right now: taken for sound, so nothing is removed and it is tried later.
        RawState.SOUND
    }

    /**
     * Writes the recording [target] out from the WAV raw take [wav]: its sound copied as it is, under a header that
     * says how long it is. Then makes sure the result plays as long as that, as [writeFromRaw] does. Throws when it
     * could not; the raw take is untouched either way. Blocking.
     */
    private fun writeFromWav(context: Context, wav: File, target: Uri, onProgress: (Float) -> Unit) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use {
            val layout = FileInputStream(wav).channel.use { from ->
                val found = checkNotNull(readWavLayout(from)) { "No sound in $wav" }
                check(found.frames > 0) { "No sound in $wav" }
                // Not closed here: the descriptor is fd's, which closes it.
                val out = FileOutputStream(it.fileDescriptor)
                out.write(wavHeader(found.sampleRate, found.channels, found.dataBytes))
                Recordings.copyRange(from, found.dataStart, found.dataBytes, out, onProgress)
                found
            }
            checkLength(it.fileDescriptor, layout.durationMs)
        }
    }

    /**
     * Writes the overdub [target] from its voice, the WAV raw take [voice], and its [note]: the backing mixed in
     * ([Mixdown]), decoded into [decoded] meanwhile. Then makes sure the result plays as long as the voice, as
     * [writeFromRaw] does. Throws when it could not; the raw take is untouched either way. Blocking.
     */
    private fun writeFromMix(
        context: Context,
        voice: File,
        note: MixNote,
        decoded: File,
        target: Uri,
        onProgress: (Float) -> Unit,
    ) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use {
            checkLength(it.fileDescriptor, Mixdown.write(context, voice, decoded, note, it.fileDescriptor, onProgress))
        }
    }

    /** Makes sure the file just written to [fd] plays about [expectedMs] long; throws if not. */
    private fun checkLength(fd: FileDescriptor, expectedMs: Long) {
        val writtenMs = Recordings.probeDuration(fd)
        check(abs(writtenMs - expectedMs) <= LENGTH_SLACK_MS + expectedMs / LENGTH_SLACK_SHARE) {
            "Written $writtenMs ms of $expectedMs ms"
        }
    }

    /**
     * Writes the recording [target] out from the raw take [raw]: every whole frame, copied as it is, never
     * re-encoded, into an .m4a with its index. Then makes sure the result is as long as the frames add up to,
     * so a raw take is never given up for a file that does not play. Throws when it could not; the raw take is
     * untouched either way. [onProgress] hears how far it has got, 0 to 1. Blocking.
     */
    private fun writeFromRaw(context: Context, raw: File, target: Uri, onProgress: (Float) -> Unit) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use {
            val (format, frames) = copyFrames(raw, it.fileDescriptor, onProgress)
            checkLength(it.fileDescriptor, format.timeUs(frames) / 1000)
        }
    }

    /**
     * Copies every whole frame of [raw] into a new .m4a at [target]; what was copied, and how many frames.
     * [onProgress] hears each further hundredth of the raw take done.
     */
    private fun copyFrames(raw: File, target: FileDescriptor, onProgress: (Float) -> Unit): Pair<AdtsFormat, Long> {
        var muxer: MediaMuxer? = null
        try {
            val buffer = ByteBuffer.allocate(ADTS_MAX_FRAME)
            val info = MediaCodec.BufferInfo()
            val total = raw.length().coerceAtLeast(1)
            var read = 0L
            var track = 0
            var frame = 0L
            val copied = raw.inputStream().buffered(Recordings.RAW_READ_BYTES).use { input ->
                readAdts(input, buffer.array()) { format, bytes ->
                    val out = muxer ?: MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
                        muxer = it
                        track = it.addTrack(format.mediaFormat())
                        it.start()
                    }
                    info.set(0, bytes, format.timeUs(frame++), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    out.writeSampleData(track, buffer, info)
                    val before = read * 100 / total
                    read += bytes
                    if (read * 100 / total > before) onProgress(read.toFloat() / total)
                }
            }
            checkNotNull(copied) { "No sound in $raw" }
            muxer?.stop()
            return copied
        } finally {
            muxer?.release()
        }
    }

    /** What an .m4a's writer needs to know about a raw take's sound. */
    private fun AdtsFormat.mediaFormat(): MediaFormat =
        MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(config()))
        }
}
