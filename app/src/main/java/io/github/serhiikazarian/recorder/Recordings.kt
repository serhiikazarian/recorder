package io.github.serhiikazarian.recorder

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Recording(
    val id: Long,
    val uri: Uri,
    /** File name without the extension. */
    val name: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val addedAtMs: Long,
)

/**
 * Recordings live in the shared `Recordings/Recorder` folder through MediaStore:
 * they are visible in any file manager and survive uninstalling the app.
 */
object Recordings {
    const val EXTENSION = ".m4a"
    private const val MIME = "audio/mp4"
    private val FOLDER = Environment.DIRECTORY_RECORDINGS + "/Recorder/"
    private val collection: Uri
        get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    val observedUri: Uri get() = collection

    /** Creates an empty file for a new recording. Returns its uri and display name. */
    fun create(context: Context): Pair<Uri, String> {
        val name = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name + EXTENSION)
            put(MediaStore.Audio.Media.MIME_TYPE, MIME)
            put(MediaStore.Audio.Media.RELATIVE_PATH, FOLDER)
        }
        val uri = context.contentResolver.insert(collection, values)
            ?: error("MediaStore refused to create a recording")
        // MediaStore appends " (1)" and so on when the name is taken, so read it back.
        return uri to (displayName(context, uri) ?: name)
    }

    /** @param exclude a file to leave out, i.e. the recording currently being written */
    fun list(context: Context, exclude: Uri? = null): List<Recording> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
        )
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
                val uri = Uri.withAppendedPath(collection, id.toString())
                if (uri == exclude) continue
                var duration = c.getLong(2)
                if (duration <= 0) duration = probeDuration(context, uri)
                result += Recording(
                    id = id,
                    uri = uri,
                    name = (c.getString(1) ?: "").removeSuffix(EXTENSION),
                    durationMs = duration,
                    sizeBytes = c.getLong(3),
                    addedAtMs = c.getLong(4) * 1000,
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

    fun delete(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.delete(uri, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    /** Strips characters that are not allowed in file names. */
    fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(80)
            .trim()

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(
            uri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.removeSuffix(EXTENSION) else null
        }

    /** MediaStore fills in the duration a moment after the file is closed; until then, ask the file. */
    private fun probeDuration(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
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
