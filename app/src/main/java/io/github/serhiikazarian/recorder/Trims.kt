package io.github.serhiikazarian.recorder

import android.content.ContentUris
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Trims a recording in place, crash-safe: a spare file and a note first, so a trim cut off midway is finished at
 * once or on the next start ([finishInterruptedTrim]). A trim locks its recording app-wide until done ([isTrimming]).
 */
object Trims {
    private const val TAG = "Trims"
    private const val KEY_TRIM = "trim"

    /**
     * Recordings being rewritten by a trim, or by finishing one at start, by id, with how many holds
     * each has. App-wide, so a screen opened while a trim runs knows about it too.
     */
    private val trimHolds = MutableStateFlow(emptyMap<Long, Int>())

    /** Whether recording [id] is being rewritten by a trim: nothing may open it until that is done. */
    fun isTrimming(id: Long): Boolean = id in trimHolds.value

    /** Marks recording [id] as being trimmed until the returned release is called. Any thread. */
    private fun holdForTrim(id: Long): () -> Unit {
        trimHolds.update { it + (id to (it[id] ?: 0) + 1) }
        return {
            trimHolds.update {
                val left = (it[id] ?: 1) - 1
                if (left > 0) it + (id to left) else it - id
            }
        }
    }

    /** An end past any recording's (24 days), for a trim that keeps all to the end; whole in µs or samples. */
    const val TO_END_MS = Int.MAX_VALUE.toLong()

    /**
     * [trim] in the background, marked as trimming from this moment (see [isTrimming]). It runs on
     * even if the screen that asked for it closes. The answer: whether it was trimmed; if not, the user is told. Only a
     * trim the user asked for ([byUser]) marks it trimmed: the wait cut off a start-on-sound take does not.
     */
    fun trimInBackground(context: Context, uri: Uri, startMs: Long, endMs: Long, byUser: Boolean): Deferred<Boolean> {
        val app = context.applicationContext
        val id = ContentUris.parseId(uri)
        val release = holdForTrim(id)
        return appScope.async {
            try {
                // Its sound changes, so its waveform goes, before and after, in case one is being read.
                Waveforms.forget(app, id)
                // Before, so a trim the next start finishes shows its new length too.
                if (byUser) Recordings.forgetListedLength(app, uri)
                trim(app, uri, startMs, endMs).also { ok ->
                    Waveforms.forget(app, id)
                    if (!ok) {
                        Recorder.notify(app, R.string.error_trim)
                    } else if (byUser) {
                        Recordings.markTrimmed(app, uri)
                    }
                }
            } finally {
                release()
            }
        }
    }

    /** Recordings an unfinished trim was rewriting, held shut with their releases. Guarded by [trimLock]. */
    private val held = HashMap<Long, () -> Unit>()

    /** Those recordings, while their trims could not be finished and the user has not been asked about them. */
    private val stuck = MutableStateFlow(emptySet<Long>())

    /** Recordings whose unfinished trims wait for the user's yes, to finish them ([answerStuck]). */
    val stuckTrim: StateFlow<Set<Long>> get() = stuck

    /** Marks each recording an interrupted trim was rewriting as being trimmed. At start, before the list shows. */
    fun holdInterruptedTrim(context: Context) = synchronized(trimLock) {
        notes(context).values.mapNotNull { it?.let(::idOf) }.forEach(::keepShut)
    }

    /** Keeps recording [id] shut until [letGo]: its file may be half written. Under [trimLock]. */
    private fun keepShut(id: Long) {
        if (id !in held) held[id] = holdForTrim(id)
    }

    /** Lets recording [id], held by [keepShut], go. Under [trimLock]. */
    private fun letGo(id: Long) {
        held.remove(id)?.invoke()
    }

    /** Keeps [ids] shut and puts their unfinished trims to the user ([stuckTrim]). Under [trimLock]. */
    private fun putToUser(ids: Set<Long>) {
        ids.forEach(::keepShut)
        stuck.update { it + ids }
    }

    /** Trim notes, one per recording ([noteKey]; one from before 5.36 under [KEY_TRIM]), by key; null if unreadable. */
    private fun notes(context: Context): Map<String, TrimNote?> = Recordings.prefs(context).all
        .filterKeys { it == KEY_TRIM || it.startsWith("$KEY_TRIM/") }
        .mapValues { (it.value as? String)?.let(TrimNote::decode) }

    /** Where recording [id]'s trim note is kept: each recording its own, so one waiting holds up no other. */
    private fun noteKey(id: Long) = "$KEY_TRIM/$id"

    /** The recording [note] points to; null if its uri is not one. */
    private fun idOf(note: TrimNote): Long? = try {
        ContentUris.parseId(Uri.parse(note.uri))
    } catch (e: RuntimeException) {
        null
    }

    /**
     * Finishes the trims held at start ([finishInterruptedTrim]), which lets their recordings go. Those it cannot stay
     * shut, their half-written files never opened, and are put to the user ([stuckTrim]). Blocking.
     */
    fun settleInterruptedTrim(context: Context) = synchronized(trimLock) {
        putToUser(finishInterruptedTrim(context))
    }

    /** The user is being asked about [ids] of the [stuckTrim]: once a start, and again on a trim of one of them. */
    fun asked(ids: Set<Long>) = stuck.update { it - ids }

    /**
     * Android's prompt for the stuck trims of [ids] answered: on [yes] they are finished, and their recordings open;
     * on a no they open as they are, and the next start, or a trim of one of them, asks again. In the background.
     */
    fun answerStuck(context: Context, ids: List<Long>, yes: Boolean) {
        val app = context.applicationContext
        appScope.launch {
            // Still not finished on a yes (storage busy): shut until a later try finishes them.
            synchronized(trimLock) { if (yes) finishInterruptedTrim(app, ids.toSet()) else ids.forEach(::letGo) }
        }
    }

    /**
     * Keeps only [startMs]..[endMs] of a recording, in place, so it keeps its name, date and spot
     * in the list. The audio is copied frame by frame, never re-encoded, so nothing is lost.
     *
     * The cut is made in a spare file first; if that fails, the recording is untouched. Only then is
     * the recording overwritten, and its note ([noteKey]) says so until the copy is complete: should
     * the process die halfway, [finishInterruptedTrim] completes the copy on the next start.
     * One trim at a time. Blocking: call off the main thread.
     */
    private fun trim(context: Context, uri: Uri, startMs: Long, endMs: Long): Boolean {
        synchronized(trimLock) {
            val id = ContentUris.parseId(uri)
            // This recording's own trim left unfinished is finished first, the new cut made from it. If it still
            // cannot be, this one waits, so the note that lets it finish later is never overwritten, and it is put to
            // the user again. Another recording's waits on its own: it holds up no trim but its recording's.
            val unfinished = finishInterruptedTrim(context, setOf(id))
            if (unfinished.isNotEmpty()) {
                putToUser(unfinished)
                return false
            }
            val prefs = Recordings.prefs(context)
            val wav = try {
                Recordings.withWav(context, uri) { _, _ -> true } == true
            } catch (e: Exception) {
                Log.w(TAG, "Could not read $uri to trim it", e)
                return false
            }
            val spare = try {
                File.createTempFile("trim", Recordings.extension(wav), trimDir(context))
            } catch (e: IOException) {
                Log.w(TAG, "No room for a spare file to trim into", e)
                return false
            }
            val ops = object : TrimOps {
                override fun cut() {
                    val keptMs = keptMs(Recordings.probeDuration(context, uri), startMs, endMs)
                    if (wav) {
                        val cut = Recordings.withWav(context, uri) { from, layout ->
                            cutWav(from, layout, spare, startMs, endMs)
                        }
                        checkNotNull(cut)
                    } else {
                        cutAudio(context, uri, spare, startMs * 1000, endMs * 1000)
                    }
                    // A cut short, should the recording stop reading early, never takes its place.
                    val cutMs = FileInputStream(spare).use { Recordings.probeDuration(it.fd) }
                    check(lengthAgrees(cutMs, keptMs)) { "Cut $cutMs ms of $keptMs ms" }
                }

                override fun note() =
                    prefs.edit().putString(noteKey(id), TrimNote(uri.toString(), spare.name).encode()).commit()

                override fun copyBack() = this@Trims.copyBack(context, spare, uri)

                override fun clearNote() = prefs.edit().remove(noteKey(id)).commit()

                override fun dropCut() {
                    spare.delete()
                }
            }
            val trimmed = try {
                trimInSteps(ops)
            } catch (e: HalfTrimmed) {
                // Maybe half written: finished now if it can be, else shut, never opened or trimmed again from what
                // it is now, and put to the user, as one cut off by the process dying.
                Log.w(TAG, "Could not rewrite $uri; finishing it from the spare", e)
                finishInterruptedTrim(context, setOf(id)).also(::putToUser).isEmpty()
            } catch (e: Exception) {
                // Untouched: the spare is gone, and there is no note.
                Log.w(TAG, "Could not trim $uri", e)
                false
            }
            if (trimmed) noteTrimmedLength(context, uri)
            return trimmed
        }
    }

    /**
     * Completes the trims of [only] (all with null) cut off while they overwrote their recordings, by the process dying
     * or a failed write. Spare files no note points to go, and each recording held shut whose note is crossed out
     * opens. The recordings among [only] still unfinished, their notes and spare files kept for the next try. Blocking,
     * under [trimLock].
     */
    private fun finishInterruptedTrim(context: Context, only: Set<Long>? = null): Set<Long> {
        val prefs = Recordings.prefs(context)
        val dir = trimDir(context)
        val chosen = { note: TrimNote -> only == null || idOf(note) in only }
        val left = finishNotes(notes(context), chosen, { finish(context, File(dir, it.cutName), it) }) { key ->
            prefs.edit().remove(key).commit()
        }
        dir.listFiles()?.let { files -> sparesToDrop(files.map { it.name }, left.values) }?.forEach {
            File(dir, it).delete()
        }
        val waiting = left.values.filterNotNull()
        held.keys.filter { id -> waiting.none { idOf(it) == id } }.forEach(::letGo)
        return waiting.filter(chosen).mapNotNull(::idOf).toSet()
    }

    /** Finishes the trim [note] points to, from its spare file [cut] ([finishTrim]); false if still unfinished. */
    private fun finish(context: Context, cut: File, note: TrimNote): Boolean {
        val uri = Uri.parse(note.uri)
        val done = finishTrim(
            object : InterruptedTrimOps {
                override fun cutReady() = cut.length() > 0

                override fun copyBack() = this@Trims.copyBack(context, cut, uri)

                override fun targetExists() = Recordings.exists(context, uri)
            },
        )
        if (done) noteTrimmedLength(context, uri) else Log.w(TAG, "Could not finish a trim of ${note.uri}; later")
        return done
    }

    /**
     * Overwrites [target] with [cut], and nothing else: the recording stays listed throughout.
     * The cut is opened first, so a missing one never empties the target.
     */
    private fun copyBack(context: Context, cut: File, target: Uri) {
        cut.inputStream().use { input ->
            val output = context.contentResolver.openOutputStream(target, "wt")
                ?: error("Cannot open $target for writing")
            output.use { input.copyTo(it) }
        }
    }

    /**
     * Lengths of recordings trimmed in this run, by id, until MediaStore has read the trimmed file
     * (it does so on its own, a moment after the file is written).
     */
    private val trimmedLengths = ConcurrentHashMap<Long, Long>()

    private fun noteTrimmedLength(context: Context, uri: Uri) {
        val length = Recordings.probeDuration(context, uri)
        if (length > 0) trimmedLengths[ContentUris.parseId(uri)] = length
    }

    /** The length to list for recording [id], whose length MediaStore gives as [storedMs]. */
    internal fun listedLength(id: Long, storedMs: Long): Long {
        val trimmed = trimmedLengths[id] ?: return storedMs
        if (!lengthOutdated(storedMs, trimmed)) trimmedLengths.remove(id)
        return trimmed
    }

    /** In app storage rather than the cache, which Android may clear while a trim still needs it. */
    private fun trimDir(context: Context) = File(context.filesDir, "trim").apply { mkdirs() }

    private val trimLock = Any()

    private fun cutAudio(context: Context, source: Uri, target: File, startUs: Long, endUs: Long) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(context, source, null)
            val format = extractor.selectAudioTrack()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val out = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = out
            val outTrack = out.addTrack(format)
            out.start()
            val buffer = ByteBuffer.allocate(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024))
            val info = MediaCodec.BufferInfo()
            var kept = 0
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val time = extractor.sampleTime
                if (time > endUs) break
                // Every AAC frame is a sync frame, so the cut can fall on any of them. Frames do overlap
                // their neighbours, so the first one kept decodes with a fade-in of a few milliseconds.
                cutTime(time, startUs, endUs)?.let {
                    info.set(0, size, it, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    out.writeSampleData(outTrack, buffer, info)
                    kept++
                }
                extractor.advance()
            }
            check(kept > 0) { "Nothing left between the handles" }
            out.stop()
        } finally {
            muxer?.release()
            extractor.release()
        }
    }

    /** Copies the part of a WAV, open in [from], that a trim keeps into [target], as a WAV of its own. */
    private fun cutWav(from: FileChannel, layout: WavLayout, target: File, startMs: Long, endMs: Long) {
        val (start, bytes) = wavCut(layout, startMs, endMs)
        FileOutputStream(target).use { out ->
            out.write(wavHeader(layout.sampleRate, layout.channels, bytes))
            Recordings.copyRange(from, start, bytes, out)
        }
    }
}

/**
 * Where a frame at [timeUs] lands in a cut that keeps [startUs]..[endUs]: its new time from the
 * start of the cut, or null when it falls outside and is left out.
 */
internal fun cutTime(timeUs: Long, startUs: Long, endUs: Long): Long? =
    if (timeUs in startUs..endUs) timeUs - startUs else null

/**
 * Whether MediaStore's length for a trimmed recording, [storedMs], is still the one from before the
 * trim, measured against the trimmed file's own length. Within a twentieth of a second is the same.
 */
internal fun lengthOutdated(storedMs: Long, trimmedMs: Long): Boolean = abs(storedMs - trimmedMs) > 50
