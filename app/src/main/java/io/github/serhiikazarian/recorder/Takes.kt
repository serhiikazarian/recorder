package io.github.serhiikazarian.recorder

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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

    /** How often finishing a stopped recording is tried again before it is left for the next start. */
    private const val FINISH_RETRIES = 3

    /** How long between those tries. */
    private const val FINISH_RETRY_MS = 2_000L

    /** How long a save waits for a WAV take's writer to close its raw take; past that, the next start saves it. */
    private const val WRITE_WAIT_MS = 10_000L

    /** After this many starts that could not build a take's file, it is written the plain way ([fileOps]). */
    private const val PLAIN_AFTER_STARTS = 3

    /** How many starts have failed to finish a file so far: this, then its uri. */
    private const val KEY_TRIES = "tries "

    /** The new file a take's sound went into instead of its own ([newFile]): this, then its uri. */
    private const val KEY_MOVED = "moved "

    /** The wait before a start-on-sound take's sound, cut once it is saved ([noteHead]): this, then its uri. */
    private const val KEY_HEAD = "head "

    /** A take the recorder ended on its own ([TakeEnd.GAVE_UP]), so a later start keeps its end: this, then its uri. */
    private const val KEY_GAVE_UP = "gave up "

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
    fun rememberInProgress(context: Context, uri: Uri): Boolean {
        forgetMove(context, uri)
        return journal(context).set(uri.toString(), Step.RECORDING)
    }

    /**
     * A recording that has stopped: its file is written out from its raw take and marked finished, so it shows
     * up everywhere. In the background, as a long take needs a while; [onDone] hears how it ended. That, and the cut
     * of the wait [headMs] before its sound, are done before the take's card lands, so nothing can open it meanwhile.
     * Should it not work out, it is tried again a few times, and failing that on the next start: the sound stays in
     * the raw take until its file is published. How the take [end]ed says how much of it is kept ([TakeEnd.kept]),
     * and whether one without a raw take is kept whatever it looks like ([settle]). Nothing is read before [written]:
     * the WAV take's writer has closed its raw take; one stuck for good leaves the take, noted, to the next start.
     */
    internal fun finishRecording(
        context: Context,
        uri: Uri,
        headMs: Long,
        end: TakeEnd,
        written: Job?,
        onDone: (Saved) -> Unit,
    ): Job {
        val app = context.applicationContext
        val journal = journal(app)
        val step = if (end == TakeEnd.CUT_OFF) Step.RECORDING else Step.PUBLISH
        // Should this not stick, a later start takes it for stopped, its last moment left out.
        if (end == TakeEnd.GAVE_UP) Recordings.prefs(app).edit().putBoolean(KEY_GAVE_UP + uri, true).commit()
        // Should this not stick, the RECORDING entry still gets the file finished on the next start.
        if (step == Step.PUBLISH && !journal.set(uri.toString(), step)) Log.w(TAG, "Could not note $uri as stopped")
        return appScope.launch {
            val closed = written == null || withTimeoutOrNull(WRITE_WAIT_MS) { written.join() } != null
            if (!closed) Log.w(TAG, "The writer of $uri is stuck: left to the next start")
            val file = fileOps(app, uri, end)
            // The length its file will have: the raw take as [end] keeps it, less the [headMs] cut once saved.
            Recordings.listAsSaving(app, uri, (rawLengthMs(app, uri, end) - headMs).coerceAtLeast(0))
            var settled = closed && settle(step, file)
            repeat(FINISH_RETRIES) {
                if (closed && !settled) {
                    delay(FINISH_RETRY_MS)
                    settled = settle(step, file)
                }
            }
            // Finished through it or not (nothing kept, left for later, moved), nothing more is written ahead.
            SaveAhead.drop(uri)
            try {
                if (settled) journal.clear(uri.toString())
                // Saved whole first; only then is the wait before its sound cut, as any trim is, before its card lands.
                if (file.published) cutHead(app, uri, file.target, headMs)?.await()
                if (settled) forgetTake(app, uri)
                onDone(
                    when {
                        !settled -> Saved.LATER
                        file.published -> Saved.YES
                        else -> Saved.NOTHING
                    },
                )
            } finally {
                // Published by now, if it could be: whoever shows its card reads the list again and finds it there.
                Recordings.doneSaving(uri)
            }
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
            if (settle(Step.DELETE, fileOps(app, uri, TakeEnd.CUT_OFF))) {
                forgetTake(app, uri)
                journal.clear(uri.toString())
            }
        }
    }

    /** The first half of [discard], for a file still being written: it is removed later, whatever happens. */
    fun noteDiscard(context: Context, uri: Uri) {
        if (!journal(context).set(uri.toString(), Step.DELETE)) Log.w(TAG, "Could not note $uri as discarded")
    }

    /**
     * The file [uri], noted by [noteDiscard], is to stay after all: a copy written whole, about to be published. Noted
     * as owed publishing until [published], so a kill in between publishes it next start.
     */
    fun keep(context: Context, uri: Uri) = journal(context).set(uri.toString(), Step.PUBLISH)

    /** The file [uri], kept by [keep], is published: nothing is owed to it any more. */
    fun published(context: Context, uri: Uri) {
        if (!journal(context).clear(uri.toString())) Log.w(TAG, "Could not cross out $uri")
    }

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
     * once kept the user is told it was cut off, rather than finding it there unexplained; its wait before the sound
     * is cut before its card lands, as on Stop. Blocking: call off the main thread.
     */
    internal suspend fun settleUnfinished(context: Context, uri: Uri, step: Step) {
        val prefs = Recordings.prefs(context)
        val tries = prefs.getInt(KEY_TRIES + uri, 0)
        val head = prefs.getLong(KEY_HEAD + uri, 0)
        val end = TakeEnd.at(step, gaveUp = prefs.getBoolean(KEY_GAVE_UP + uri, false))
        val file = fileOps(context, uri, end, plain = tries >= PLAIN_AFTER_STARTS)
        val cutOff = step == Step.RECORDING
        if (cutOff) Recordings.listAsSaving(context, uri, (rawLengthMs(context, uri, end) - head).coerceAtLeast(0))
        val settled = try {
            settle(step, file).also { ok ->
                if (ok) journal(context).clear(uri.toString())
                // A cut that fails leaves the wait in, and never stops the other takes being settled.
                if (file.published) cutHead(context, uri, file.target, head)?.let { runCatching { it.await() } }
            }
        } finally {
            if (cutOff) Recordings.doneSaving(uri)
        }
        if (settled) {
            forgetTake(context, uri)
            val kept = cutOff && file.published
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

    /**
     * Notes the wait before the sound of the take [uri], [headMs], so a later start still cuts it should this process
     * die before [finishRecording] does.
     */
    fun noteHead(context: Context, uri: Uri, headMs: Long) {
        if (!Recordings.prefs(context).edit().putLong(KEY_HEAD + uri, headMs).commit()) Log.w(TAG, "Head of $uri lost")
    }

    /**
     * Cuts the wait [headMs] before the sound of the take [uri], published in [target]; null when there is none. Once
     * published, never later: the user may have trimmed it since. Its note goes first, and the take's journal entry
     * before it is called, so a kill meanwhile never has the next start cut it twice, nor take a file half copied
     * back for broken: one the trim began, its own note finishes. Should that not stick, the wait stays.
     */
    private fun cutHead(context: Context, uri: Uri, target: Uri, headMs: Long): Deferred<Boolean>? {
        if (headMs <= 0 || !Recordings.prefs(context).edit().remove(KEY_HEAD + uri).commit()) return null
        return Trims.trimInBackground(context, target, headMs, Trims.TO_END_MS, byUser = false)
    }

    /** What was noted of the take [uri] for a later start, no longer needed once it is settled. */
    private fun forgetTake(context: Context, uri: Uri) = Recordings.prefs(context).edit()
        .remove(KEY_HEAD + uri).remove(KEY_GAVE_UP + uri).remove(KEY_TRIES + uri).apply()

    /** What a take cut off says: with the setup not done, that it is the likely cause. */
    private fun cutOffWords(context: Context) =
        if (BackgroundSetup.status(context).allSet) R.string.cut_off else R.string.cut_off_setup

    /**
     * How long the recording made from the raw take of [uri] plays, as the take [end]ed ([TakeEnd.kept]), for its
     * card while it is written out; 0 when it cannot tell.
     */
    private fun rawLengthMs(context: Context, uri: Uri, end: TakeEnd): Long = try {
        val wav = wavFile(context, uri)
        if (wav.exists()) {
            FileInputStream(wav).channel.use(::readWavLayout)?.kept(end)?.durationMs ?: 0
        } else {
            countFrames(rawFile(context, uri))
                ?.let { (format, frames) -> format.timeUs(end.kept(frames, format.perSecond())) / 1000 } ?: 0
        }
    } catch (e: IOException) {
        0
    }

    /**
     * The real steps of [settle] for the recording [uri], which [end]ed so. With [plain], its file is written straight
     * from the raw take, unchecked: a WAV raw take as a WAV of its own, unmixed and unraised, whatever it was to be.
     */
    private fun fileOps(context: Context, uri: Uri, end: TakeEnd, plain: Boolean = false) = object : FileOps {
        val raw = rawFile(context, uri)
        val wav = wavFile(context, uri)

        /** Where the recording ends up: [uri], or a new file should Android have removed that one ([moved]). */
        var target = moved(context, uri) ?: uri

        /** The file was written the [plain] way. */
        var plainly = false

        /** [target] was published: the take is kept, told without asking MediaStore again, which may not answer. */
        var published = false

        override fun raw() = if (wav.exists()) wavState(wav) else rawState(raw)

        override fun build(): Boolean {
            val before = target
            val into = buildInto(Recordings.isPending(context, target), plainWav = plain && wav.exists()) {
                Recordings.exists(context, target)
            }
            if (into == BuildInto.KEEP) return true
            if (into == BuildInto.WAIT) return false
            val mix = try {
                if (plain) null else Mixdown.read(context, uri)
            } catch (e: IOException) {
                return false
            }
            if (into == BuildInto.NEW_FILE) {
                val from = if (wav.exists()) wav else raw
                target = newFile(context, uri, from, wav = mix?.wav ?: wav.exists()) ?: return false
            }
            return try {
                // Most of it was written while it recorded; should that not work out, it is written whole.
                val ahead = mayFinishAhead(plain = plain, ownFile = target == uri) &&
                    SaveAhead.finish(uri, end, ::checkLength)
                if (!ahead) writeWhole(context, uri, target, mix, end, plain = plain)
                plainly = plain
                // The files it was meant for before, if still there, are no longer needed.
                (setOf(uri, before) - target).forEach { Recordings.delete(context, it) }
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
        }.also { if (it) forgetMove(context, uri) }

        override fun look() = Recordings.look(context, target)

        override fun exists() = Recordings.exists(context, uri)

        override fun publish() = Recordings.publish(context, target).also { if (it) published = true }

        override fun delete() = Recordings.delete(context, uri)
    }

    /**
     * Writes [target] whole from the raw take of [uri], as it [end]ed: the [plain] way, or from its [mix], its WAV take
     * or its AAC take ([writeFrom]). Throws when it could not; the raw take is untouched either way. Blocking.
     */
    private fun writeWhole(context: Context, uri: Uri, target: Uri, mix: MixNote?, end: TakeEnd, plain: Boolean) {
        val raw = rawFile(context, uri)
        val wav = wavFile(context, uri)
        when (writeFrom(plain = plain, mix = mix != null, wav = wav.exists())) {
            WriteFrom.PLAIN_WAV -> writeFromWav(context, wav, target, end, verify = false)
            WriteFrom.PLAIN_RAW -> writeFromRaw(context, raw, target, end, verify = false)
            WriteFrom.MIX -> writeFromMix(context, uri, wav, checkNotNull(mix), target, end)
            WriteFrom.WAV -> writeFromWav(context, wav, target, end)
            WriteFrom.RAW -> writeFromRaw(context, raw, target, end)
        }
    }

    /**
     * A new file for the take begun as [uri], a [wav] or an .m4a: Android removes an unfinished file after a week.
     * Named by when its raw take [from] ended. Null if it cannot be made right now.
     */
    private fun newFile(context: Context, uri: Uri, from: File, wav: Boolean): Uri? = try {
        Recordings.insertPending(context, takeName(from.lastModified()), wav).also {
            Recordings.carryOverdub(context, uri, it)
            Recordings.prefs(context).edit().putString(KEY_MOVED + uri, it.toString()).commit()
        }
    } catch (e: RuntimeException) {
        null
    }

    /**
     * The new file the take [uri] was last written into instead of its own ([newFile]): a start after the process
     * died writes into it again, rather than leaving it hidden and making another.
     */
    private fun moved(context: Context, uri: Uri): Uri? =
        Recordings.prefs(context).getString(KEY_MOVED + uri, null)?.let(Uri::parse)

    private fun forgetMove(context: Context, uri: Uri) =
        Recordings.prefs(context).edit().remove(KEY_MOVED + uri).apply()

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
    private fun writeFromWav(context: Context, wav: File, target: Uri, end: TakeEnd, verify: Boolean = true) {
        val fd = Recordings.openForWriting(context, target)
        fd.use {
            val layout = FileInputStream(wav).channel.use { from ->
                val found = readKeptLayout(from, end, wav)
                WavCopy(from, it.fileDescriptor).finish(found)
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
    private fun writeFromMix(context: Context, uri: Uri, voice: File, note: MixNote, target: Uri, end: TakeEnd) {
        val fd = Recordings.openForWriting(context, target)
        fd.use { checkLength(it.fileDescriptor, Mixdown.write(context, uri, voice, note, it.fileDescriptor, end)) }
    }

    /** Makes sure the file just written to [fd] plays about [expectedMs] long; throws if not. */
    private fun checkLength(fd: FileDescriptor, expectedMs: Long) {
        val writtenMs = Recordings.probeDuration(fd)
        check(lengthAgrees(writtenMs, expectedMs)) {
            "Written $writtenMs ms of $expectedMs ms"
        }
    }

    /**
     * Writes the recording [target] out from the raw take [raw]: its whole frames ([copyFrames]), copied as they are,
     * never re-encoded, into an .m4a with its index. Then, unless [verify] is off, makes sure the result is as long as
     * the frames add up to, so a raw take is never given up for a file that does not play. Throws when it could not;
     * the raw take is untouched either way. Blocking.
     */
    private fun writeFromRaw(context: Context, raw: File, target: Uri, end: TakeEnd, verify: Boolean = true) {
        val fd = Recordings.openForWriting(context, target)
        fd.use {
            val (format, frames) = copyFrames(raw, it.fileDescriptor, end)
            if (verify) checkLength(it.fileDescriptor, format.timeUs(frames) / 1000)
        }
    }

    /**
     * Copies every whole frame of [raw] that its recording keeps, as the take [end]ed, into a new .m4a at [target];
     * what was copied, and how many frames.
     */
    private fun copyFrames(raw: File, target: FileDescriptor, end: TakeEnd): Pair<AdtsFormat, Long> =
        M4aCopy(target).use { m4a ->
            // Counted first: how many are kept depends on how many there are.
            val kept = countFrames(raw)?.let { (format, frames) -> end.kept(frames, format.perSecond()) } ?: 0
            val format = FileInputStream(raw).channel.use { from ->
                val frames = AdtsFrames(from)
                frames.next { at, bytes ->
                    if (m4a.written < kept) m4a.copy(from, checkNotNull(frames.format), at, bytes)
                }
                frames.format
            }
            checkNotNull(format) { "No sound in $raw" }
            m4a.finish()
            format to m4a.written
        }

    /** The format of the raw take [raw] and how many whole frames it has; null when it has none. */
    private fun countFrames(raw: File): Pair<AdtsFormat, Long>? = FileInputStream(raw).channel.use { from ->
        val frames = AdtsFrames(from).apply { next() }
        frames.format?.let { it to frames.count }
    }
}
