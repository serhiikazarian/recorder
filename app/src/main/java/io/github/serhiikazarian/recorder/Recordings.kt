package io.github.serhiikazarian.recorder

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** How a stopped recording ended up ([Recordings.finishRecording]). */
enum class Saved {
    /** Written out and in the list. */
    YES,

    /** No sound was captured, so nothing was kept. */
    NOTHING,

    /** Could not be finished now; its sound is kept, and the next start finishes it. */
    LATER,
}

/**
 * A stopped take that is taking a while to be written out: the card the list shows for it meanwhile, and how
 * far the writing has got, 0 to 1.
 */
data class Saving(val recording: Recording, val progress: Float)

data class Recording(
    val id: Long,
    val uri: Uri,
    /** File name without the extension. */
    val name: String,
    val durationMs: Long,
    val addedAtMs: Long,
    /** Swiped to the right in the list; kept as the file's favourite mark, so other apps see it too. */
    val bookmarked: Boolean = false,
    /** An uncompressed .wav rather than an .m4a ([AudioInput.wav]). */
    val wav: Boolean = false,
)

/**
 * Recordings live in the shared `Recordings/Recorder` folder through MediaStore:
 * they are visible in any file manager and survive uninstalling the app.
 */
object Recordings {
    const val EXTENSION = ".m4a"
    private const val TAG = "Recordings"
    private const val MIME = "audio/mp4"
    private const val WAV_EXTENSION = ".wav"

    /** The type Android itself gives a .wav, so MediaStore keeps the name as it is. */
    private const val WAV_MIME = "audio/x-wav"
    private const val PREFS = "recordings"

    /** 1.81 and before: the one recording in progress; read once, then replaced by [KEY_OPS]. */
    private const val KEY_IN_PROGRESS = "in_progress"
    private const val KEY_OPS = "ops"
    private const val KEY_TRIM = "trim"
    private val FOLDER = Environment.DIRECTORY_RECORDINGS + "/Recorder/"

    /** A raw take is AAC frames with a header each (ADTS). */
    private const val RAW_EXTENSION = ".aac"

    /** How much of a raw take is read from storage at a time. */
    private const val RAW_READ_BYTES = 256 * 1024

    /** How far a file written from a raw take may differ in length from what its frames add up to: this... */
    private const val LENGTH_SLACK_MS = 1_000L

    /** ...plus this share of the length: one fiftieth. */
    private const val LENGTH_SLACK_SHARE = 50

    /**
     * How long writing a stopped take out may take before the list shows its card coming down: about as long as
     * a short take needs to appear, so only a long one is shown this way.
     */
    private const val SAVING_CARD_AFTER_MS = 400L

    /** How often finishing a stopped recording is tried again before it is left for the next start. */
    private const val FINISH_RETRIES = 3

    /** How long between those tries. */
    private const val FINISH_RETRY_MS = 2_000L
    private val NAME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.US)

    /** Every audio file on the phone; the list watches it for changes. */
    val collection: Uri
        get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Creates an empty file for a new recording. Returns its uri and display name.
     * The file is marked pending, so other apps (and the list) see it only once [publish]
     * says it is finished. A pending file nobody publishes is removed by Android after a week.
     */
    fun create(context: Context, wav: Boolean): Pair<Uri, String> {
        val name = takeName(System.currentTimeMillis())
        val uri = insertPending(context, name, wav)
        // MediaStore appends " (1)" and so on when the name is taken, so read it back.
        return uri to (displayName(context, uri) ?: name)
    }

    /** The name a recording made at [atMs] gets: its date and time. */
    private fun takeName(atMs: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), ZoneId.systemDefault()).format(NAME_FORMAT)

    /**
     * Makes a new recording with the same sound as [source], called [name] (or "[name] (1)" and so on when that
     * is taken). It joins the list as the newest. A big one takes a while: past [SAVING_CARD_AFTER_MS] its card
     * is listed already and comes down as the copying goes, like a long take being saved ([saving]). Blocking:
     * call off the main thread.
     */
    fun copy(context: Context, source: Recording, name: String): Boolean {
        var created: Uri? = null
        return try {
            val uri = insertPending(context, sanitize(name), source.wav)
            created = uri
            val card = appScope.launch { listAsSaving(context.applicationContext, uri, source.durationMs) }
            try {
                copyWhole(context, source.uri, uri) { done -> noteSaving(uri, done) }
                check(publish(context, uri)) { "MediaStore did not finish $uri" }
            } finally {
                // Waited for, so the card is never listed after it has been taken off the list here.
                runBlocking { card.cancelAndJoin() }
                doneSaving(uri)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy ${source.uri}", e)
            created?.let { delete(context, it) }
            false
        }
    }

    /** Copies every byte of [source] into [target]; [onProgress] hears how far it has got, 0 to 1. */
    private fun copyWhole(context: Context, source: Uri, target: Uri, onProgress: (Float) -> Unit) {
        val resolver = context.contentResolver
        val fd = resolver.openFileDescriptor(source, "r") ?: error("Cannot read $source")
        ParcelFileDescriptor.AutoCloseInputStream(fd).channel.use { from ->
            val output = resolver.openOutputStream(target, "w") ?: error("Cannot write $target")
            output.use { copyRange(from, 0, from.size(), it, onProgress) }
        }
    }

    /** A new, empty file in the recordings folder, hidden as pending until [publish]. */
    private fun insertPending(context: Context, name: String, wav: Boolean): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name + extension(wav))
            put(MediaStore.Audio.Media.MIME_TYPE, if (wav) WAV_MIME else MIME)
            put(MediaStore.Audio.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: error("MediaStore refused a new file")
    }

    /** @param exclude a file to leave out, i.e. the recording currently being written */
    fun list(context: Context, exclude: Uri? = null): List<Recording> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.IS_FAVORITE,
        )
        val excludeId = exclude?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
        val result = ArrayList<Recording>()
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
            arrayOf(FOLDER),
            "${MediaStore.Audio.Media.DATE_ADDED} DESC, ${MediaStore.Audio.Media._ID} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (id == excludeId) continue
                val uri = ContentUris.withAppendedId(collection, id)
                var duration = listedLength(id, c.getLong(2))
                if (duration <= 0) duration = probeDuration(context, uri)
                val fileName = c.getString(1) ?: ""
                result += Recording(
                    id = id,
                    uri = uri,
                    name = baseName(fileName),
                    durationMs = duration,
                    addedAtMs = c.getLong(3) * 1000,
                    bookmarked = c.getInt(4) != 0,
                    wav = fileName.endsWith(WAV_EXTENSION, ignoreCase = true),
                )
            }
        }
        return result
    }

    fun rename(context: Context, recording: Recording, newName: String): Boolean {
        val clean = sanitize(newName)
        if (clean.isEmpty()) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, clean + extension(recording.wav))
            }
            context.contentResolver.update(recording.uri, values, null, null) > 0
        } catch (e: RuntimeException) {
            false
        }
    }

    fun bookmark(context: Context, uri: Uri, on: Boolean): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_FAVORITE, if (on) 1 else 0) }
        context.contentResolver.update(uri, values, null, null) > 0
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not bookmark $uri", e)
        false
    }

    /** Marks a finished recording as complete, so it shows up everywhere. */
    fun publish(context: Context, uri: Uri): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null) > 0
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not publish $uri", e)
        false
    }

    fun delete(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.delete(uri, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    /**
     * Whether MediaStore still lists [uri], finished, pending or in the trash; null when it cannot
     * tell right now. Only a confirmed false counts as gone.
     */
    private fun exists(context: Context, uri: Uri): Boolean? = try {
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media._ID), args, null)?.use { it.count > 0 }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not tell whether $uri is still there", e)
        null
    }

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

    /**
     * [trim] in the background, marked as trimming from this moment (see [isTrimming]). It runs on
     * even if the screen that asked for it closes. The answer: whether it was trimmed.
     */
    fun trimInBackground(context: Context, recording: Recording, startMs: Long, endMs: Long): Deferred<Boolean> {
        val app = context.applicationContext
        val release = holdForTrim(recording.id)
        return appScope.async {
            try {
                // Its sound changes, so its waveform goes, before and after, in case one is being read.
                Waveforms.forget(app, recording.id)
                trim(app, recording.uri, startMs, endMs).also { Waveforms.forget(app, recording.id) }
            } finally {
                release()
            }
        }
    }

    /**
     * Marks the recording an interrupted trim was rewriting as being trimmed, until the returned
     * release is called once [finishInterruptedTrim] is done. Call at start, before the list opens.
     */
    fun holdInterruptedTrim(context: Context): () -> Unit {
        val note = prefs(context).getString(KEY_TRIM, null)?.let(TrimNote::decode) ?: return {}
        val id = try {
            ContentUris.parseId(Uri.parse(note.uri))
        } catch (e: RuntimeException) {
            return {}
        }
        return holdForTrim(id)
    }

    /**
     * Keeps only [startMs]..[endMs] of a recording, in place, so it keeps its name, date and spot
     * in the list. The audio is copied frame by frame, never re-encoded, so nothing is lost.
     *
     * The cut is made in a spare file first; if that fails, the recording is untouched. Only then is
     * the recording overwritten, and a note in [KEY_TRIM] says so until the copy is complete: should
     * the process die halfway, [finishInterruptedTrim] completes the copy on the next start.
     * One trim at a time. Blocking: call off the main thread.
     */
    private fun trim(context: Context, uri: Uri, startMs: Long, endMs: Long): Boolean {
        synchronized(trimLock) {
            // A trim left unfinished earlier is finished first. If it still cannot be, this one waits,
            // so the note that lets it finish later is never overwritten.
            if (!finishInterruptedTrim(context)) return false
            val prefs = prefs(context)
            val wav = try {
                withWav(context, uri) { _, _ -> true } == true
            } catch (e: Exception) {
                Log.w(TAG, "Could not read $uri to trim it", e)
                return false
            }
            val spare = try {
                File.createTempFile("trim", extension(wav), trimDir(context))
            } catch (e: IOException) {
                Log.w(TAG, "No room for a spare file to trim into", e)
                return false
            }
            val ops = object : TrimOps {
                override fun cut() = if (wav) {
                    checkNotNull(withWav(context, uri) { from, layout -> cutWav(from, layout, spare, startMs, endMs) })
                } else {
                    cutAudio(context, uri, spare, startMs * 1000, endMs * 1000)
                }

                override fun note() =
                    prefs.edit().putString(KEY_TRIM, TrimNote(uri.toString(), spare.name).encode()).commit()

                override fun copyBack() = this@Recordings.copyBack(context, spare, uri)

                override fun clearNote() = prefs.edit().remove(KEY_TRIM).commit()

                override fun dropCut() {
                    spare.delete()
                }
            }
            val trimmed = try {
                trimInSteps(ops)
            } catch (e: Exception) {
                // Either untouched, or half written with the note and the spare kept to finish it later.
                Log.w(TAG, "Could not trim $uri", e)
                false
            }
            if (trimmed) noteTrimmedLength(context, uri)
            return trimmed
        }
    }

    /**
     * Completes a trim cut off by the process dying while it overwrote the recording, and clears
     * away spare files left by trims that never got that far. False if one is still unfinished, its
     * note and spare file kept for the next try. Blocking: call off the main thread.
     */
    fun finishInterruptedTrim(context: Context): Boolean = synchronized(trimLock) {
        val prefs = prefs(context)
        val note = prefs.getString(KEY_TRIM, null)?.let(TrimNote::decode)
        val dir = trimDir(context)
        if (note != null) {
            val cut = File(dir, note.cutName)
            val uri = Uri.parse(note.uri)
            val done = finishTrim(
                object : InterruptedTrimOps {
                    override fun cutReady() = cut.length() > 0

                    override fun copyBack() = this@Recordings.copyBack(context, cut, uri)

                    override fun targetExists() = this@Recordings.exists(context, uri)
                },
            )
            if (!done) {
                Log.w(TAG, "Could not finish an interrupted trim of ${note.uri}; trying again later")
                return@synchronized false
            }
            noteTrimmedLength(context, uri)
        }
        // The spare files go only once nothing points to them.
        if (prefs.contains(KEY_TRIM) && !prefs.edit().remove(KEY_TRIM).commit()) return@synchronized false
        dir.listFiles()?.forEach { it.delete() }
        true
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
        val length = probeDuration(context, uri)
        if (length > 0) trimmedLengths[ContentUris.parseId(uri)] = length
    }

    /** The length to list for recording [id], whose length MediaStore gives as [storedMs]. */
    private fun listedLength(id: Long, storedMs: Long): Long {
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
            copyRange(from, start, bytes, out)
        }
    }

    /**
     * Runs [use] on the 16-bit WAV [uri], open, and where its sound lies. Null when it is not one (an .m4a, or a
     * WAV of another kind). Throws when it cannot be opened. Blocking.
     */
    internal fun <T> withWav(context: Context, uri: Uri, use: (FileChannel, WavLayout) -> T): T? {
        val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open $uri")
        return ParcelFileDescriptor.AutoCloseInputStream(fd).channel.use { channel ->
            readWavLayout(channel)?.let { use(channel, it) }
        }
    }

    /** Copies [bytes] from [from] at [start] to [to]; [onProgress] hears each further hundredth done. */
    private fun copyRange(
        from: FileChannel,
        start: Long,
        bytes: Long,
        to: OutputStream,
        onProgress: (Float) -> Unit = {},
    ) {
        val buffer = ByteBuffer.allocate(RAW_READ_BYTES)
        var done = 0L
        while (done < bytes) {
            buffer.clear()
            buffer.limit(minOf(RAW_READ_BYTES.toLong(), bytes - done).toInt())
            val read = from.read(buffer, start + done)
            check(read > 0) { "The sound ended early" }
            to.write(buffer.array(), 0, read)
            val before = done * 100 / bytes
            done += read
            if (done * 100 / bytes > before) onProgress(done.toFloat() / bytes)
        }
    }

    /**
     * What is owed to each recording file should the process die (see [Step]): one entry per file, so
     * a new recording never pushes out an older one still unfinished. Saved with commit(), whose
     * answer says whether the entry reached the disk.
     */
    private fun journal(context: Context): Journal = synchronized(this) {
        journalInstance ?: run {
            val prefs = prefs(context)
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
            val card = launch { listAsSaving(app, uri, lengthMs) }
            file.onProgress = { done -> noteSaving(uri, done) }
            var settled = settle(step, file)
            repeat(FINISH_RETRIES) {
                if (!settled) {
                    delay(FINISH_RETRY_MS)
                    settled = settle(step, file)
                }
            }
            // Published by now, if it could be: whoever shows its card reads the list again and finds it there.
            card.cancelAndJoin()
            doneSaving(uri)
            if (settled) journal.clear(uri.toString())
            onDone(
                when {
                    !settled -> Saved.LATER
                    isPending(app, file.target) == false -> Saved.YES
                    else -> Saved.NOTHING
                },
            )
        }
    }

    private val mutableSaving = MutableStateFlow(emptyMap<Long, Saving>())

    /**
     * Stopped takes, and copies, that are taking a while to be written out ([SAVING_CARD_AFTER_MS] or more), by
     * id. The list shows their cards meanwhile, coming down as the writing goes, so a long take's wait is a
     * slow drop and not a gap. One leaves only after its file is published, or could not be for now.
     */
    val saving: StateFlow<Map<Long, Saving>> = mutableSaving.asStateFlow()

    /** Whether recording [id] is still being written out: nothing may open it until that is done. */
    fun isSaving(id: Long): Boolean = id in mutableSaving.value

    /** Lists the take [uri] as being saved, once that has taken [SAVING_CARD_AFTER_MS], if it can be read. */
    private suspend fun listAsSaving(context: Context, uri: Uri, lengthMs: Long) {
        delay(SAVING_CARD_AFTER_MS)
        val card = try {
            val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
            val columns = arrayOf(MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED)
            context.contentResolver.query(uri, columns, args, null)?.use { c ->
                if (!c.moveToFirst()) return
                val fileName = c.getString(0) ?: ""
                val wav = fileName.endsWith(WAV_EXTENSION, ignoreCase = true)
                Recording(ContentUris.parseId(uri), uri, baseName(fileName), lengthMs, c.getLong(1) * 1000, wav = wav)
            }
        } catch (e: RuntimeException) {
            null
        } ?: return
        mutableSaving.update { it + (card.id to Saving(card, progress = 0f)) }
    }

    /** The writing of the take [uri] has got as far as [done], 0 to 1; never back, should it be tried again. */
    private fun noteSaving(uri: Uri, done: Float) = mutableSaving.update { now ->
        val id = uri.lastPathSegment?.toLongOrNull()
        val saving = now[id] ?: return@update now
        if (done <= saving.progress) now else now + (saving.recording.id to saving.copy(progress = done))
    }

    /** The writing of [uri] is over, done or not: it is no longer listed as being saved. */
    private fun doneSaving(uri: Uri) =
        mutableSaving.update { now -> now.filterKeys { it.toString() != uri.lastPathSegment } }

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
            val pending = isPending(context, target)
            // Already a saved recording, perhaps trimmed since: never written over.
            if (pending == false) return true
            if (pending == null) {
                if (this@Recordings.exists(context, target) != false) return false
                // Android removes an unfinished file after a week. The take gets a new one, named by when it ended.
                val isWav = wav.exists()
                target = try {
                    insertPending(context, takeName((if (isWav) wav else raw).lastModified()), isWav)
                } catch (e: RuntimeException) {
                    return false
                }
            }
            return try {
                if (wav.exists()) {
                    writeFromWav(context, wav, target, onProgress)
                } else {
                    writeFromRaw(context, raw, target, onProgress)
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not write $target from its raw take", e)
                false
            }
        }

        override fun dropRaw() = (raw.delete() || !raw.exists()) && (wav.delete() || !wav.exists())

        override fun look() = this@Recordings.look(context, target)

        override fun exists() = this@Recordings.exists(context, uri)

        override fun publish() = this@Recordings.publish(context, target)

        override fun delete() = this@Recordings.delete(context, uri)
    }

    /**
     * The raw take of the recording [uri]: its sound as it comes in while recording, in the app's own storage,
     * in a form that is whole at every moment (see Adts.kt). Named by the recording's id; it goes once the
     * recording's file has been written out from it and published.
     */
    fun rawFile(context: Context, uri: Uri): File = File(takesDir(context), uri.lastPathSegment + RAW_EXTENSION)

    /** A WAV take's raw take ([WavTake]): a WAV whose header does not yet say how long it is. Named as [rawFile]. */
    fun wavFile(context: Context, uri: Uri): File = File(takesDir(context), uri.lastPathSegment + WAV_EXTENSION)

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
                copyRange(from, found.dataStart, found.dataBytes, out, onProgress)
                found
            }
            val writtenMs = probeDuration(it.fileDescriptor)
            check(abs(writtenMs - layout.durationMs) <= LENGTH_SLACK_MS + layout.durationMs / LENGTH_SLACK_SHARE) {
                "Written $writtenMs ms of ${layout.durationMs} ms"
            }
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
            val expectedMs = format.timeUs(frames) / 1000
            val writtenMs = probeDuration(it.fileDescriptor)
            check(abs(writtenMs - expectedMs) <= LENGTH_SLACK_MS + expectedMs / LENGTH_SLACK_SHARE) {
                "Written $writtenMs ms of $expectedMs ms"
            }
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
            val copied = raw.inputStream().buffered(RAW_READ_BYTES).use { input ->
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

    /**
     * Whether [uri] is still unfinished (pending); false once it is a saved recording; null when it is gone
     * or cannot be told right now.
     */
    private fun isPending(context: Context, uri: Uri): Boolean? = try {
        val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.IS_PENDING), args, null)
            ?.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not tell whether $uri is finished", e)
        null
    }

    /** Opens [uri] and reads its length, telling a file that is gone from one that is only out of reach. */
    private fun look(context: Context, uri: Uri): FileState {
        val fd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: FileNotFoundException) {
            return if (exists(context, uri) == false) FileState.MISSING else FileState.UNKNOWN
        } catch (e: Exception) {
            Log.w(TAG, "$uri not readable now", e)
            return FileState.UNKNOWN
        }
        // Null when the media provider has just crashed, not when the file is gone.
        fd ?: return FileState.UNKNOWN
        // The file is open, so a length that cannot be read is in the file itself.
        return fd.use { if (probeDuration(it.fileDescriptor) > 0) FileState.PLAYABLE else FileState.BROKEN }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun extension(wav: Boolean) = if (wav) WAV_EXTENSION else EXTENSION

    /** A file name without its .m4a or .wav. */
    private fun baseName(fileName: String) = fileName.removeSuffix(EXTENSION).removeSuffix(WAV_EXTENSION)

    /** The type to share [recordings] as: theirs, or any sound when they are of both kinds. */
    fun shareType(recordings: List<Recording>): String = when {
        recordings.all { it.wav } -> WAV_MIME
        recordings.none { it.wav } -> MIME
        else -> "audio/*"
    }

    /** Strips characters that are not allowed in file names. */
    fun sanitize(name: String): String = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.')
        .take(80)
        .trim()

    /** Reads the name of a file, pending or not. */
    private fun displayName(context: Context, uri: Uri): String? = context.contentResolver.query(
        uri,
        arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
        Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) },
        null,
    )?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.let(::baseName) else null
    }

    /** MediaStore fills in the duration a moment after the file is closed; until then, ask the file. */
    private fun probeDuration(context: Context, uri: Uri): Long = probeDuration { setDataSource(context, uri) }

    private fun probeDuration(fd: FileDescriptor): Long = probeDuration { setDataSource(fd) }

    private inline fun probeDuration(open: MediaMetadataRetriever.() -> Unit): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.open()
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // nothing to do
            }
        }
    }
}

/**
 * Where a frame at [timeUs] lands in a cut that keeps [startUs]..[endUs]: its new time from the
 * start of the cut, or null when it falls outside and is left out.
 */
internal fun cutTime(timeUs: Long, startUs: Long, endUs: Long): Long? =
    if (timeUs in startUs..endUs) timeUs - startUs else null

/** A trim that is overwriting a recording: the recording's uri and the spare file holding the cut. */
internal data class TrimNote(val uri: String, val cutName: String) {
    fun encode() = "$cutName\n$uri"

    companion object {
        fun decode(text: String): TrimNote? {
            val cutName = text.substringBefore('\n', missingDelimiterValue = "")
            val uri = text.substringAfter('\n', missingDelimiterValue = "")
            return if (cutName.isEmpty() || uri.isEmpty()) null else TrimNote(uri, cutName)
        }
    }
}

/** Selects the first audio track and returns its format. Throws if there is none. */
internal fun MediaExtractor.selectAudioTrack(): MediaFormat {
    val track = (0 until trackCount).first {
        getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    }
    selectTrack(track)
    return getTrackFormat(track)
}

/**
 * Whether MediaStore's length for a trimmed recording, [storedMs], is still the one from before the
 * trim, measured against the trimmed file's own length. Within a twentieth of a second is the same.
 */
internal fun lengthOutdated(storedMs: Long, trimmedMs: Long): Boolean = abs(storedMs - trimmedMs) > 50
