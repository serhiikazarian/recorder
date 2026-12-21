package io.github.serhiikazarian.recorder

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Never changed once made: a list read afresh rebuilds only the rows whose recording differs, not every row. */
@Immutable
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
    /** Recorded over another recording ([Recorder.overdub]); noted by the app ([Recordings.markOverdub]). */
    val overdub: Boolean = false,
    /**
     * Made by this install. One made before a reinstall or on another phone Android counts as another app's:
     * changing it needs the user's yes first ([Recordings.locked]).
     */
    val owned: Boolean = true,
    /** Its tag: [SoundTag.OVERDUB] for an overdub, otherwise what it sounds like, once heard ([SoundTags]). */
    val heard: SoundTag? = null,
)

/**
 * Recordings live in the shared `Recordings/Recorder` folder through MediaStore:
 * they are visible in any file manager and survive uninstalling the app.
 */
object Recordings {
    const val EXTENSION = ".m4a"
    private const val TAG = "Recordings"
    private const val MIME = "audio/mp4"
    internal const val WAV_EXTENSION = ".wav"

    /** The type Android itself gives a .wav, so MediaStore keeps the name as it is. */
    private const val WAV_MIME = "audio/x-wav"
    private const val PREFS = "recordings"

    /** The ids of the recordings made as overdubs: the file itself cannot say. */
    private const val KEY_OVERDUBS = "overdubs"

    /** The ids of the recordings trimmed in the app ([markTrimmed]). */
    private const val KEY_TRIMMED = "trimmed"

    /** Before a recording's id: the length its card was listed with from Stop ([listSaving], [shownLength]). */
    private const val KEY_LISTED = "listed:"
    private val FOLDER = Environment.DIRECTORY_RECORDINGS + "/Recorder/"

    /** How much of a raw take is read from storage at a time. */
    internal const val RAW_READ_BYTES = 256 * 1024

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

    /**
     * Begins a copy of [source], called [name] (or "[name] (1)" and so on when that is taken): a new, empty
     * recording, the newest in the list. Its card is listed as being saved ([saving]) from now until [finishCopy]
     * ends, so it can come down while the sound is copied. Null if it could not be begun. Blocking: call off the
     * main thread.
     */
    fun startCopy(context: Context, source: Recording, name: String): Recording? = try {
        val asked = sanitize(name)
        val uri = insertPending(context, asked, source.wav)
        // A copy cut off by the process dying is removed at the next start, not left hidden for a week.
        Takes.noteDiscard(context, uri)
        if (source.overdub) markOverdub(context, uri)
        val length = source.durationMs
        // MediaStore's own word on the name and the time, else what was asked for.
        val card = savingCard(context, uri, length) ?: Recording(
            id = ContentUris.parseId(uri),
            uri = uri,
            name = asked,
            durationMs = length,
            addedAtMs = System.currentTimeMillis(),
            wav = source.wav,
            overdub = source.overdub,
        )
        card.also { listSaving(context, it) }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not begin a copy of ${source.uri}", e)
        null
    }

    /**
     * Fills the [copy] begun by [startCopy] with the sound of [source] and finishes it. Whether that worked: if
     * not, nothing is left of the copy. Blocking: call off the main thread.
     */
    fun finishCopy(context: Context, source: Recording, copy: Uri): Boolean = try {
        copyWhole(context, source.uri, copy)
        // Before it is published: a finished copy is never taken for one cut off, and a kill here publishes it next
        // start.
        check(Takes.keep(context, copy)) { "Could not note $copy as kept" }
        check(publish(context, copy)) { "MediaStore did not finish $copy" }
        Takes.published(context, copy)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not copy ${source.uri}", e)
        delete(context, copy)
        false
    } finally {
        doneSaving(copy)
    }

    /** Copies every byte of [source] into [target]. */
    private fun copyWhole(context: Context, source: Uri, target: Uri) {
        val resolver = context.contentResolver
        val fd = resolver.openFileDescriptor(source, "r") ?: error("Cannot read $source")
        ParcelFileDescriptor.AutoCloseInputStream(fd).channel.use { from ->
            val output = resolver.openOutputStream(target, "w") ?: error("Cannot write $target")
            output.use { copyRange(from, 0, from.size(), it) }
        }
    }

    /** A new, empty file in the recordings folder, hidden as pending until [publish]. */
    internal fun insertPending(context: Context, name: String, wav: Boolean): Uri {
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
            MediaStore.Audio.Media.OWNER_PACKAGE_NAME,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val excludeId = exclude?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
        val overdubs = overdubs(context)
        val prefs = prefs(context)
        val result = ArrayList<Recording>()
        context.contentResolver.query(
            collection,
            projection,
            // Only the app's own kinds of file in its own folder, whoever owns them: an earlier install's recordings
            // count as another app's. Audio of other kinds another app puts there is not listed, nor renamed.
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND " +
                "(${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?)",
            arrayOf(FOLDER, "%$EXTENSION", "%$WAV_EXTENSION"),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (id == excludeId) continue
                val uri = ContentUris.withAppendedId(collection, id)
                val stored = Trims.listedLength(id, c.getLong(2))
                val duration = shownLength(
                    prefs.getLong(KEY_LISTED + id, 0),
                    stored.takeIf { it > 0 } ?: probeDuration(context, uri),
                )
                val fileName = c.getString(1) ?: ""
                val owned = c.getString(5) == context.packageName
                // On a new phone, earlier recordings were all added the day they were copied: their own time is in
                // their name, else in the file.
                val addedAtMs = if (owned) c.getLong(3) * 1000 else takeTime(baseName(fileName)) ?: c.getLong(6) * 1000
                result += Recording(
                    id = id,
                    uri = uri,
                    name = baseName(fileName),
                    durationMs = duration,
                    addedAtMs = addedAtMs,
                    bookmarked = c.getInt(4) != 0,
                    wav = isWav(fileName),
                    overdub = id.toString() in overdubs,
                    owned = owned,
                )
            }
        }
        return result.sortedWith(compareByDescending<Recording> { it.addedAtMs }.thenByDescending { it.id })
    }

    /** Lets the list show the recordings an earlier install made, which Android counts as another app's. */
    val readPermission: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    /** Whether the folder is there already, so an earlier install may have left recordings in it. Blocking. */
    @Suppress("DEPRECATION") // the plain path is enough to see whether the folder exists
    fun folderExists(): Boolean =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RECORDINGS), "Recorder").isDirectory

    /** Recordings the user let this run of the app change ([allow]); Android's yes lasts at least as long. */
    private val allowed = ConcurrentHashMap.newKeySet<Long>()

    /** Those of [recordings] that need the user's yes before they are changed: an earlier install made them. */
    fun locked(recordings: List<Recording>): List<Recording> = recordings.filter { !it.owned && it.id !in allowed }

    /** Android's prompt to let this app change [recordings]. */
    fun writeRequest(context: Context, recordings: List<Recording>): IntentSender =
        MediaStore.createWriteRequest(context.contentResolver, recordings.map { it.uri }).intentSender

    /** Android's prompt to delete [recordings]: it deletes them itself once the user says yes. */
    fun deleteRequest(context: Context, recordings: List<Recording>): IntentSender =
        MediaStore.createDeleteRequest(context.contentResolver, recordings.map { it.uri }).intentSender

    /** The user said yes to changing [recordings]. */
    fun allow(recordings: List<Recording>) = recordings.forEach { allowed += it.id }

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
        (context.contentResolver.delete(uri, null, null) > 0).also { if (it) forgetListedLength(context, uri) }
    } catch (e: RuntimeException) {
        false
    }

    /**
     * Whether MediaStore still lists [uri], finished, pending or in the trash; null when it cannot
     * tell right now. Only a confirmed false counts as gone.
     */
    internal fun exists(context: Context, uri: Uri): Boolean? = try {
        val args = withPending().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media._ID), args, null)?.use { it.count > 0 }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not tell whether $uri is still there", e)
        null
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

    /** Copies [bytes] from [from] at [start] to [to]. */
    internal fun copyRange(from: FileChannel, start: Long, bytes: Long, to: OutputStream) {
        val buffer = ByteBuffer.allocate(RAW_READ_BYTES)
        var done = 0L
        while (done < bytes) {
            buffer.clear()
            buffer.limit(minOf(RAW_READ_BYTES.toLong(), bytes - done).toInt())
            val read = from.read(buffer, start + done)
            check(read > 0) { "The sound ended early" }
            to.write(buffer.array(), 0, read)
            done += read
        }
    }

    private val mutableSaving = MutableStateFlow(emptyMap<Long, Recording>())

    /**
     * Stopped takes still being written out, and every copy, each from its start, by id. The list shows their cards
     * meanwhile, bouncing where they landed until written, so a long wait is part of the drop and not a gap. One
     * leaves only after its file is published, or could not be for now.
     */
    val saving: StateFlow<Map<Long, Recording>> = mutableSaving.asStateFlow()

    /** Whether recording [id] is still being written out: nothing may open it until that is done. */
    fun isSaving(id: Long): Boolean = id in mutableSaving.value

    /**
     * Lists the take [uri] as being saved, if it can be read: from Stop, so its card bounces until it plays. Listed
     * only after 400 ms (to 2.87), a card already shown could land just before and stop bouncing while still saved.
     */
    internal fun listAsSaving(context: Context, uri: Uri, lengthMs: Long) =
        savingCard(context, uri, lengthMs)?.let { listSaving(context, it) }

    /** The card for the unfinished recording [uri], [lengthMs] long, as MediaStore names it; null if it cannot say. */
    private fun savingCard(context: Context, uri: Uri, lengthMs: Long): Recording? = try {
        val args = withPending()
        val columns = arrayOf(MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED)
        context.contentResolver.query(uri, columns, args, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val fileName = c.getString(0) ?: ""
            val id = ContentUris.parseId(uri)
            val wav = isWav(fileName)
            val overdub = id.toString() in overdubs(context)
            Recording(id, uri, baseName(fileName), lengthMs, c.getLong(1) * 1000, wav = wav, overdub = overdub)
        }
    } catch (e: RuntimeException) {
        null
    }

    /** Lists [card] as being saved, and its length as the one its card keeps once saved ([shownLength]). */
    private fun listSaving(context: Context, card: Recording) {
        mutableSaving.update { it + (card.id to card) }
        if (card.durationMs > 0) prefs(context).edit().putLong(KEY_LISTED + card.id, card.durationMs).apply()
    }

    /** [uri] was trimmed by the user or deleted: its card shows its file's length from now on. */
    fun forgetListedLength(context: Context, uri: Uri) =
        prefs(context).edit().remove(KEY_LISTED + ContentUris.parseId(uri)).commit()

    /** The writing of [uri] is over, done or not: it is no longer listed as being saved. */
    internal fun doneSaving(uri: Uri) =
        mutableSaving.update { now -> now.filterKeys { it.toString() != uri.lastPathSegment } }

    /**
     * Whether [uri] is still unfinished (pending); false once it is a saved recording; null when it is gone
     * or cannot be told right now.
     */
    internal fun isPending(context: Context, uri: Uri): Boolean? = try {
        val args = withPending()
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.IS_PENDING), args, null)
            ?.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not tell whether $uri is finished", e)
        null
    }

    /** Opens [uri] and reads its length, telling a file that is gone from one that is only out of reach. */
    internal fun look(context: Context, uri: Uri): FileState {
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

    /** Notes the new recording [uri] as an overdub, for its mark in the list. */
    fun markOverdub(context: Context, uri: Uri) = note(context, KEY_OVERDUBS, uri)

    /** Notes [uri] as trimmed: Trim marks no empty ends on it again (Serj: not once "already manipulated"). */
    fun markTrimmed(context: Context, uri: Uri) = note(context, KEY_TRIMMED, uri)

    /** Whether [uri] has been trimmed in the app ([markTrimmed]). */
    fun trimmed(context: Context, uri: Uri): Boolean =
        ContentUris.parseId(uri).toString() in noted(context, KEY_TRIMMED)

    /** Adds [uri]'s id to the set kept under [key]. */
    @Synchronized
    private fun note(context: Context, key: String, uri: Uri) {
        val id = ContentUris.parseId(uri).toString()
        prefs(context).edit().putStringSet(key, noted(context, key) + id).apply()
    }

    /** The ids kept under [key] ([note]). */
    private fun noted(context: Context, key: String): Set<String> = prefs(context).getStringSet(key, null).orEmpty()

    /** Notes [to], a new file for the take begun as [from], as an overdub when [from] was one. */
    fun carryOverdub(context: Context, from: Uri, to: Uri) {
        if (ContentUris.parseId(from).toString() in overdubs(context)) markOverdub(context, to)
    }

    /** The ids of every recording noted by [markOverdub]. */
    private fun overdubs(context: Context): Set<String> = noted(context, KEY_OVERDUBS)

    internal fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun extension(wav: Boolean) = if (wav) WAV_EXTENSION else EXTENSION

    /** A file name without its .m4a or .wav, in any case: one copied in may be named Idea.WAV. */
    internal fun baseName(fileName: String) = fileName.withoutEnd(EXTENSION).withoutEnd(WAV_EXTENSION)

    private fun String.withoutEnd(end: String) = if (endsWith(end, ignoreCase = true)) dropLast(end.length) else this

    /** The type to share [recordings] as: theirs, or any sound when they are of both kinds. */
    fun shareType(recordings: List<Recording>): String = when {
        recordings.all { it.wav } -> WAV_MIME
        recordings.none { it.wav } -> MIME
        else -> "audio/*"
    }

    /** Strips characters that are not allowed in file names; cut to 80, an emoji the cut would split left out. */
    fun sanitize(name: String): String = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.')
        .take(80)
        .trimEnd(Char::isHighSurrogate)
        .trim()

    /** Query arguments that take in files still pending (unfinished) too. */
    private fun withPending() = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }

    /** Whether [fileName] is a WAV recording's. */
    private fun isWav(fileName: String) = fileName.endsWith(WAV_EXTENSION, ignoreCase = true)

    /** Opens [uri] to be written afresh; throws when it cannot. */
    internal fun openForWriting(context: Context, uri: Uri): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "rwt") ?: error("Cannot open $uri for writing")

    /** Reads the name of a file, pending or not. */
    private fun displayName(context: Context, uri: Uri): String? = context.contentResolver.query(
        uri,
        arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
        withPending(),
        null,
    )?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.let(::baseName) else null
    }

    /** MediaStore fills in the duration a moment after the file is closed; until then, ask the file. */
    internal fun probeDuration(context: Context, uri: Uri): Long = probeDuration { setDataSource(context, uri) }

    internal fun probeDuration(fd: FileDescriptor): Long = probeDuration { setDataSource(fd) }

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

/** Selects the first audio track and returns its format. Throws if there is none. */
internal fun MediaExtractor.selectAudioTrack(): MediaFormat {
    val track = (0 until trackCount).first {
        getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    }
    selectTrack(track)
    return getTrackFormat(track)
}
