package io.github.serhiikazarian.recorder

import android.content.ContentUris
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlinx.coroutines.Job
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

    /** An overdub's or a Music mode take's note ([MixNote]), and an overdub's backing while decoded ([Mixdown]). */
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

    /** After this many starts that could not build a take's file, it is written the plain way ([fileOps]). */
    private const val PLAIN_AFTER_STARTS = 3

    /** How many starts have failed to finish a file so far: this, then its uri. */
    private const val KEY_TRIES = "tries "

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
            val file = fileOps(app, uri, step)
            Recordings.listAsSaving(app, uri, lengthMs)
            var settled = settle(step, file)
            repeat(FINISH_RETRIES) {
                if (!settled) {
                    delay(FINISH_RETRY_MS)
                    settled = settle(step, file)
                }
            }
            // Published by now, if it could be: whoever shows its card reads the list again and finds it there.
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
            SaveAhead.drop(uri)
            if (settle(Step.DELETE, fileOps(app, uri, Step.DELETE))) journal.clear(uri.toString())
        }
    }

    /** The first half of [discard], for a file still being written: it is removed later, whatever happens. */
    fun noteDiscard(context: Context, uri: Uri) {
        if (!journal(context).set(uri.toString(), Step.DELETE)) Log.w(TAG, "Could not note $uri as discarded")
    }

    /** The file [uri], noted by [noteDiscard], is to stay after all: a copy written whole, about to be published. */
    fun keep(context: Context, uri: Uri) = journal(context).clear(uri.toString())

    /**
     * Every file still owed something from an earlier run. Only meaningful in a fresh process, read
     * before it starts recording. A raw take no entry points to (the journal was lost) is noted here as cut off
     * mid-recording, so its sound is found and finished like any other.
     */
    internal fun unfinished(context: Context): Map<Uri, Step> {
        val journal = journal(context)
        val noted = journal.all().keys.mapTo(HashSet()) { Uri.parse(it).lastPathSegment }
        takesDir(context).listFiles().orEmpty()
            .filter { it.name.endsWith(RAW_EXTENSION) || it.name.endsWith(Recordings.WAV_EXTENSION) }
            .mapNotNull { it.name.substringBeforeLast('.').takeIf { id -> id !in noted }?.toLongOrNull() }
            .forEach { journal.set(ContentUris.withAppendedId(Recordings.collection, it).toString(), Step.RECORDING) }
        return journal.all().mapKeys { Uri.parse(it.key) }
    }

    /**
     * Finishes what [step] says is owed to [uri], left by a process that died (see [settle]). A take cut off
     * mid-recording is written out from its raw take, up to its last whole frame, and published. Anything that
     * cannot be told for certain right now (storage still mounting after a reboot) stays noted for the next
     * start. One that [PLAIN_AFTER_STARTS] starts could not finish is no longer tried the same way for ever, unseen:
     * its file is written the plain way, and the user is told. A take cut off is listed as being saved meanwhile, and
     * once kept the user is told it was cut off, rather than finding it there unexplained. Blocking: call off the main
     * thread.
     */
    internal fun settleUnfinished(context: Context, uri: Uri, step: Step) {
        val prefs = Recordings.prefs(context)
        val tries = prefs.getInt(KEY_TRIES + uri, 0)
        val file = fileOps(context, uri, step, plain = tries >= PLAIN_AFTER_STARTS)
        val cutOff = step == Step.RECORDING
        if (cutOff) Recordings.listAsSaving(context, uri, rawLengthMs(context, uri))
        val settled = try {
            settle(step, file)
        } finally {
            if (cutOff) Recordings.doneSaving(uri)
        }
        if (settled) {
            journal(context).clear(uri.toString())
            prefs.edit().remove(KEY_TRIES + uri).apply()
            val kept = cutOff && Recordings.isPending(context, file.target) == false
            if (file.plainly) {
                Recorder.warn(context, R.string.saved_plain)
            } else if (kept) {
                Recorder.warn(context, cutOffWords(context))
            }
        } else {
            prefs.edit().putInt(KEY_TRIES + uri, tries + 1).apply()
            Log.w(TAG, "Left $uri (${step.name}) for the next start, after ${tries + 1}")
        }
    }

    /** What a take cut off says: with the setup not done, that it is the likely cause. */
    private fun cutOffWords(context: Context) =
        if (BackgroundSetup.status(context).allSet) R.string.cut_off else R.string.cut_off_setup

    /** How long the raw take of [uri] plays, for its card while it is written out; 0 when it cannot tell. */
    private fun rawLengthMs(context: Context, uri: Uri): Long = try {
        val wav = wavFile(context, uri)
        if (wav.exists()) {
            FileInputStream(wav).channel.use(::readWavLayout)?.durationMs ?: 0
        } else {
            countFrames(rawFile(context, uri))?.let { (format, frames) -> format.timeUs(frames) / 1000 } ?: 0
        }
    } catch (e: IOException) {
        0
    }

    /**
     * The real steps of [settle] for the recording [uri]. With [plain], its file is written straight from the raw
     * take, unchecked: a WAV raw take as a WAV of its own, unmixed and unraised, whatever the take was to be.
     */
    private fun fileOps(context: Context, uri: Uri, step: Step, plain: Boolean = false) = object : FileOps {
        val raw = rawFile(context, uri)
        val stopped = step == Step.PUBLISH
        val wav = wavFile(context, uri)

        /** Where the recording ends up: [uri], or a new file should Android have removed that one meanwhile. */
        var target = uri

        /** The file was written the [plain] way. */
        var plainly = false

        override fun raw() = if (wav.exists()) wavState(wav) else rawState(raw)

        override fun build(): Boolean {
            val pending = Recordings.isPending(context, target)
            // Already a saved recording, perhaps trimmed since: never written over.
            if (pending == false) return true
            val mix = try {
                if (plain) null else Mixdown.read(context, uri)
            } catch (e: IOException) {
                return false
            }
            // The plain way's WAV may not be what the take's own file was named for: it gets one of its own.
            if (pending == null || (plain && wav.exists())) {
                if (pending == null && Recordings.exists(context, target) != false) return false
                val from = if (wav.exists()) wav else raw
                target = newFile(context, uri, from, wav = mix?.wav ?: wav.exists()) ?: return false
            }
            return try {
                when {
                    plain && wav.exists() -> writeFromWav(context, wav, target, stopped = stopped, verify = false)
                    plain -> writeFromRaw(context, raw, target, stopped = stopped, verify = false)
                    // Most of it was written while it recorded; should that not work out, it is written whole.
                    target == uri && SaveAhead.finish(uri, stopped, ::checkLength) -> Unit
                    mix != null -> writeFromMix(context, uri, wav, mix, target, stopped)
                    wav.exists() -> writeFromWav(context, wav, target, stopped)
                    else -> writeFromRaw(context, raw, target, stopped)
                }
                plainly = plain
                // The file it was first meant for, if still there, is no longer needed.
                if (target != uri) Recordings.delete(context, uri)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not write $target from its raw take", e)
                // Not left behind: the next try makes its own.
                if (target != uri) Recordings.delete(context, target)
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
     * A new file for the take begun as [uri], a [wav] or an .m4a: Android removes an unfinished file after a week.
     * Named by when its raw take [from] ended. Null if it cannot be made right now.
     */
    private fun newFile(context: Context, uri: Uri, from: File, wav: Boolean): Uri? = try {
        Recordings.insertPending(context, takeName(from.lastModified()), wav)
            .also { Recordings.carryOverdub(context, uri, it) }
    } catch (e: RuntimeException) {
        null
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

    /** An overdub's or a Music mode take's note, beside its voice ([MixNote]). Named as [rawFile]. */
    fun mixFile(context: Context, uri: Uri): File = File(takesDir(context), uri.lastPathSegment + MIX_EXTENSION)

    /**
     * An overdub's backing, decoded for its mix ([Mixdown.prepare]) until the take is saved. Named as [rawFile]; in
     * the cache, as one decoded after its take was discarded is left behind.
     */
    fun backingFile(context: Context, uri: Uri): File = File(context.cacheDir, uri.lastPathSegment + BACKING_EXTENSION)

    /**
     * Removes decoded backings ([backingFile]) no take is owed any more: 2.68-2.89 left one behind for a take
     * discarded while it decoded. Listed before the journal is read, so a take begun meanwhile, noted before it
     * decodes, keeps its own. Blocking.
     */
    fun clearBackings(context: Context) {
        val found = context.cacheDir.listFiles { file -> BACKING_EXTENSION in file.name }.orEmpty()
        val owed = journal(context).all().keys.mapTo(HashSet()) { Uri.parse(it).lastPathSegment }
        found.filter { it.name.substringBefore('.') !in owed }.forEach { it.delete() }
    }

    private fun takesDir(context: Context) = File(context.filesDir, "takes").apply { mkdirs() }

    private fun rawState(raw: File): RawState = when {
        !raw.exists() -> RawState.NONE
        else -> try {
            val frames = FileInputStream(raw).channel.use { AdtsFrames(it).apply { next(max = 1) }.count }
            if (frames > 0) RawState.SOUND else RawState.EMPTY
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
     * says how long it is. Then, unless [verify] is off, makes sure the result plays as long as that, as [writeFromRaw]
     * does. Throws when it could not; the raw take is untouched either way. Blocking.
     */
    private fun writeFromWav(context: Context, wav: File, target: Uri, stopped: Boolean, verify: Boolean = true) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use {
            val layout = FileInputStream(wav).channel.use { from ->
                val found = checkNotNull(readWavLayout(from)) { "No sound in $wav" }.kept(stopped)
                check(found.frames > 0) { "No sound in $wav" }
                // Not closed here: the descriptor is fd's, which closes it.
                val out = FileOutputStream(it.fileDescriptor)
                out.write(wavHeader(found.sampleRate, found.channels, found.dataBytes))
                Recordings.copyRange(from, found.dataStart, found.dataBytes, out)
                found
            }
            if (verify) checkLength(it.fileDescriptor, layout.durationMs)
        }
    }

    /**
     * Writes the overdub [uri] into [target] from its voice, the WAV raw take [voice], and its [note]: the backing
     * mixed in ([Mixdown]). Then makes sure the result plays as long as the voice, as [writeFromRaw] does. Throws when
     * it could not; the raw take is untouched either way. Blocking.
     */
    private fun writeFromMix(context: Context, uri: Uri, voice: File, note: MixNote, target: Uri, stopped: Boolean) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use { checkLength(it.fileDescriptor, Mixdown.write(context, uri, voice, note, it.fileDescriptor, stopped)) }
    }

    /** Makes sure the file just written to [fd] plays about [expectedMs] long; throws if not. */
    private fun checkLength(fd: FileDescriptor, expectedMs: Long) {
        val writtenMs = Recordings.probeDuration(fd)
        check(abs(writtenMs - expectedMs) <= LENGTH_SLACK_MS + expectedMs / LENGTH_SLACK_SHARE) {
            "Written $writtenMs ms of $expectedMs ms"
        }
    }

    /**
     * Writes the recording [target] out from the raw take [raw]: its whole frames ([copyFrames]), copied as they are,
     * never re-encoded, into an .m4a with its index. Then, unless [verify] is off, makes sure the result is as long as
     * the frames add up to, so a raw take is never given up for a file that does not play. Throws when it could not;
     * the raw take is untouched either way. Blocking.
     */
    private fun writeFromRaw(context: Context, raw: File, target: Uri, stopped: Boolean, verify: Boolean = true) {
        val fd = context.contentResolver.openFileDescriptor(target, "rwt") ?: error("Cannot open $target for writing")
        fd.use {
            val (format, frames) = copyFrames(raw, it.fileDescriptor, stopped)
            if (verify) checkLength(it.fileDescriptor, format.timeUs(frames) / 1000)
        }
    }

    /**
     * Copies every whole frame of [raw] into a new .m4a at [target], once [stopped] all but the Stop tap's end
     * ([keptOnStop]); what was copied, and how many frames.
     */
    private fun copyFrames(raw: File, target: FileDescriptor, stopped: Boolean): Pair<AdtsFormat, Long> {
        var muxer: MediaMuxer? = null
        try {
            val buffer = ByteBuffer.allocate(ADTS_MAX_FRAME)
            val info = MediaCodec.BufferInfo()
            var track = 0
            var frame = 0L
            // Counted first: how many are kept depends on how many there are.
            val counted = if (stopped) countFrames(raw) else null
            val kept = counted?.let { (format, frames) ->
                keptOnStop(frames, format.sampleRate.toDouble() / SAMPLES_PER_AAC_FRAME)
            } ?: Long.MAX_VALUE
            val copied = readFrames(raw, buffer) { format, bytes ->
                if (frame < kept) {
                    val out = muxer ?: MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
                        muxer = it
                        track = it.addTrack(format.mediaFormat())
                        it.start()
                    }
                    info.set(0, bytes, format.timeUs(frame++), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    out.writeSampleData(track, buffer, info)
                }
            }
            checkNotNull(copied) { "No sound in $raw" }
            muxer?.stop()
            return copied.first to frame
        } finally {
            muxer?.release()
        }
    }

    /** Reads every whole frame of the raw take [raw] into [buffer], handing each to [onFrame] ([AdtsFrames]). */
    private fun readFrames(raw: File, buffer: ByteBuffer, onFrame: (AdtsFormat, Int) -> Unit) =
        FileInputStream(raw).channel.use { from ->
            val frames = AdtsFrames(from)
            frames.next { at, bytes ->
                buffer.clear()
                buffer.limit(bytes)
                from.readFully(buffer, at)
                buffer.flip()
                onFrame(checkNotNull(frames.format), bytes)
            }
            frames.format?.let { it to frames.count }
        }

    /** The format of the raw take [raw] and how many whole frames it has; null when it has none. */
    private fun countFrames(raw: File): Pair<AdtsFormat, Long>? = FileInputStream(raw).channel.use { from ->
        val frames = AdtsFrames(from).apply { next() }
        frames.format?.let { it to frames.count }
    }
}

/** What an .m4a's writer needs to know about a raw take's sound. */
internal fun AdtsFormat.mediaFormat(): MediaFormat =
    MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(config()))
    }
