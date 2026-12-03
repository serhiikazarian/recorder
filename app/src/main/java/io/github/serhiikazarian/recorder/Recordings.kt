package io.github.serhiikazarian.recorder

import android.content.ContentResolver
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
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class Recording(
    val id: Long,
    val uri: Uri,
    /** File name without the extension. */
    val name: String,
    val durationMs: Long,
    val addedAtMs: Long,
)

/**
 * Recordings live in the shared `Recordings/Recorder` folder through MediaStore:
 * they are visible in any file manager and survive uninstalling the app.
 */
object Recordings {
    const val EXTENSION = ".m4a"
    private const val TAG = "Recordings"
    private const val MIME = "audio/mp4"
    private const val PREFS = "recordings"
    private const val KEY_IN_PROGRESS = "in_progress"
    private const val KEY_TRIM = "trim"
    private val FOLDER = Environment.DIRECTORY_RECORDINGS + "/Recorder/"
    private val NAME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.US)

    /** Every audio file on the phone; the list watches it for changes. */
    val collection: Uri
        get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Creates an empty file for a new recording. Returns its uri and display name.
     * The file is marked pending, so other apps (and the list) see it only once [publish]
     * says it is finished. A pending file nobody publishes is removed by Android after a week.
     */
    fun create(context: Context): Pair<Uri, String> {
        val name = LocalDateTime.now().format(NAME_FORMAT)
        val uri = insertPending(context, name)
        // MediaStore appends " (1)" and so on when the name is taken, so read it back.
        return uri to (displayName(context, uri) ?: name)
    }

    /**
     * Makes a new recording with the same sound as [source], called [name] (or "[name] (1)" and so
     * on when that is taken). It joins the list as the newest. Blocking: call off the main thread.
     */
    fun copy(context: Context, source: Uri, name: String): Boolean = copyToNew(context, source, name) != null

    /** [copy], giving the new recording's uri, or null if it could not be made. */
    private fun copyToNew(context: Context, source: Uri, name: String): Uri? {
        var created: Uri? = null
        return try {
            val uri = insertPending(context, sanitize(name))
            created = uri
            val resolver = context.contentResolver
            resolver.openInputStream(source).use { input ->
                checkNotNull(input) { "Cannot read $source" }
                resolver.openOutputStream(uri, "w").use { output ->
                    input.copyTo(checkNotNull(output) { "Cannot write $uri" })
                }
            }
            check(publish(context, uri)) { "MediaStore did not finish $uri" }
            uri
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy $source", e)
            created?.let { delete(context, it) }
            null
        }
    }

    /** A new, empty file in the recordings folder, hidden as pending until [publish]. */
    private fun insertPending(context: Context, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name + EXTENSION)
            put(MediaStore.Audio.Media.MIME_TYPE, MIME)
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
                result += Recording(
                    id = id,
                    uri = uri,
                    name = (c.getString(1) ?: "").removeSuffix(EXTENSION),
                    durationMs = duration,
                    addedAtMs = c.getLong(3) * 1000,
                )
            }
        }
        return result
    }

    fun rename(context: Context, uri: Uri, newName: String): Boolean {
        val clean = sanitize(newName)
        if (clean.isEmpty()) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, clean + EXTENSION)
            }
            context.contentResolver.update(uri, values, null, null) > 0
        } catch (e: RuntimeException) {
            false
        }
    }

    /** Marks a finished recording as complete, so it shows up everywhere. */
    fun publish(context: Context, uri: Uri): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null) > 0
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not publish $uri", e)
        false
    }

    /** Retries [publish] a few times in the background, then runs [then] there if it worked. */
    fun publishInBackground(context: Context, uri: Uri, then: () -> Unit) {
        val app = context.applicationContext
        appScope.launch {
            repeat(5) {
                delay(2_000)
                if (publish(app, uri)) {
                    then()
                    return@launch
                }
            }
        }
    }

    fun delete(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.delete(uri, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    /** [delete] in the background, then [then] there too. For callers on the main thread. */
    fun deleteInBackground(context: Context, uri: Uri, then: () -> Unit) {
        val app = context.applicationContext
        appScope.launch {
            delete(app, uri)
            then()
        }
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
    fun trim(context: Context, uri: Uri, startMs: Long, endMs: Long): Boolean {
        synchronized(trimLock) {
            // A trim left unfinished earlier is finished first. If it still cannot be, this one waits,
            // so the note that lets it finish later is never overwritten.
            if (!finishInterruptedTrim(context)) return false
            val prefs = prefs(context)
            val cut = try {
                File.createTempFile("trim", EXTENSION, trimDir(context))
            } catch (e: IOException) {
                Log.w(TAG, "No room for a spare file to trim into", e)
                return false
            }
            try {
                cutAudio(context, uri, cut, startMs * 1000, endMs * 1000)
                prefs.edit().putString(KEY_TRIM, TrimNote(uri.toString(), cut.name).encode()).commit()
            } catch (e: Exception) {
                Log.w(TAG, "Could not cut $uri", e)
                cut.delete()
                return false
            }
            try {
                copyBack(context, cut, uri)
            } catch (e: Exception) {
                // The recording may be half written: the note and the cut stay, so it is finished later.
                Log.w(TAG, "Could not overwrite $uri with its trimmed copy", e)
                return false
            }
            prefs.edit().remove(KEY_TRIM).commit()
            cut.delete()
            noteTrimmedLength(context, uri)
            return true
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
            try {
                if (cut.length() > 0) copyBack(context, cut, uri)
                // 1.36 to 1.39 hid the recording while trimming and could leave it hidden (see recoverHidden).
                publish(context, uri)
                noteTrimmedLength(context, uri)
            } catch (e: FileNotFoundException) {
                Log.w(TAG, "The recording an interrupted trim was writing is gone: ${note.uri}", e)
            } catch (e: Exception) {
                Log.w(TAG, "Could not finish an interrupted trim of ${note.uri}", e)
                return@synchronized false
            }
        }
        prefs.edit().remove(KEY_TRIM).commit()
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
     * Brings back recordings left hidden. Recorder 1.36 to 1.39 marked a recording unfinished for a
     * moment after trimming it, so MediaStore would read its new length; when marking it finished
     * again failed, the trim reported an error and the recording vanished from every app, though its
     * sound was all there. Each hidden recording in the folder that plays is made visible again; if
     * MediaStore still refuses, its sound is copied into a new recording of the same name.
     * The recording being made now, if any, is left alone. Blocking: call off the main thread.
     */
    fun recoverHidden(context: Context) {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Audio.Media.RELATIVE_PATH} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(FOLDER))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
        }
        val hidden = try {
            context.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), args, null)?.use { c ->
                buildList<Uri> { while (c.moveToNext()) add(ContentUris.withAppendedId(collection, c.getLong(0))) }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not look for hidden recordings", e)
            null
        } ?: return
        for (uri in hidden) {
            if (uri.toString() == prefs(context).getString(KEY_IN_PROGRESS, null)) continue
            val playable = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { probeDuration(it.fileDescriptor) > 0 }
            } catch (e: Exception) {
                null
            }
            if (playable != true) continue // still being written, or never finished: Android clears it
            Log.w(TAG, "Bringing back a hidden recording: $uri")
            if (publish(context, uri)) continue
            val name = displayName(context, uri) ?: continue
            val copy = copyToNew(context, uri, name) ?: continue
            delete(context, uri)
            rename(context, copy, name) // takes back the name, now free, rather than "name (1)"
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

    /** Notes the file being written, so it can be dealt with if the process dies mid-recording. */
    fun rememberInProgress(context: Context, uri: Uri) {
        synchronized(this) {
            prefs(context).edit().putString(KEY_IN_PROGRESS, uri.toString()).apply()
        }
    }

    /** Forgets [uri] as the file in progress, unless a newer recording has taken its place. */
    fun forgetInProgress(context: Context, uri: Uri) {
        val prefs = prefs(context)
        synchronized(this) {
            if (prefs.getString(KEY_IN_PROGRESS, null) == uri.toString()) {
                prefs.edit().remove(KEY_IN_PROGRESS).apply()
            }
        }
    }

    /**
     * The file a recording was being written to when the process last died, if any. Only
     * meaningful in a fresh process, before it starts recording. It stays noted until
     * [settleInterrupted] has dealt with it.
     */
    fun interrupted(context: Context): Uri? = prefs(context).getString(KEY_IN_PROGRESS, null)?.let(Uri::parse)

    /**
     * Deals with a file left behind by a recording that never finished, then forgets it. Such a
     * file has no index (MediaRecorder writes it on stop), so no player can open it and it would
     * only sit in the list as a broken entry. A file that does play is published and kept. One that
     * cannot be read or changed right now (storage still mounting after a reboot) stays noted, so
     * the next start tries again. Blocking: call off the main thread.
     */
    fun settleInterrupted(context: Context, uri: Uri) {
        val fd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: FileNotFoundException) {
            null // already gone
        } catch (e: Exception) {
            Log.w(TAG, "Leftover recording not readable now; trying again next time", e)
            return
        }
        val settled = when {
            fd == null -> true
            fd.use { probeDuration(it.fileDescriptor) > 0 } -> publish(context, uri)
            else -> {
                Log.w(TAG, "Removing an unfinished recording left by a killed process: $uri")
                delete(context, uri)
            }
        }
        if (settled) forgetInProgress(context, uri)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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
        if (c.moveToFirst()) c.getString(0)?.removeSuffix(EXTENSION) else null
    }

    /** MediaStore fills in the duration a moment after the file is closed; until then, ask the file. */
    private fun probeDuration(context: Context, uri: Uri): Long = probeDuration { setDataSource(context, uri) }

    private fun probeDuration(fd: java.io.FileDescriptor): Long = probeDuration { setDataSource(fd) }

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
