package io.github.serhiikazarian.recorder

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A newer Recorder on GitHub. */
data class Release(val version: String, val apkUrl: String, val sizeBytes: Long)

/**
 * Updates straight from the GitHub releases, where every signed APK is published.
 * Nothing runs in the background or on its own: the app checks only when the user taps
 * "Check for updates", downloads only when they say so, and hands the file to Android's
 * own installer. The installer accepts it only if it carries the same signature as this app.
 */
object Updater {
    private const val TAG = "Updater"
    private const val LATEST = "https://api.github.com/repos/serhiikazarian/recorder/releases/latest"
    private const val TIMEOUT_MS = 15_000

    /** The install time of the update whose first open was already welcomed. */
    private const val KEY_WELCOMED = "welcomed_update"

    fun installedVersion(context: Context): String = installed(context).versionName ?: "0"

    /**
     * True once after each update, read on the first open after it; never after a fresh install. An update is
     * told by its install time, so one installed again by hand counts too.
     */
    fun justUpdated(context: Context): Boolean {
        val info = installed(context)
        val prefs = Recordings.prefs(context)
        if (info.lastUpdateTime == info.firstInstallTime || prefs.getLong(KEY_WELCOMED, 0) == info.lastUpdateTime) {
            return false
        }
        prefs.edit().putLong(KEY_WELCOMED, info.lastUpdateTime).apply()
        return true
    }

    private fun installed(context: Context): PackageInfo {
        val manager = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            manager.getPackageInfo(context.packageName, 0)
        }
    }

    /**
     * The newest release if it is newer than what is installed, null if this is the newest.
     * @throws IOException when GitHub cannot be reached or answers with something unexpected
     */
    suspend fun check(context: Context): Release? = withContext(Dispatchers.IO) {
        val connection = open(LATEST).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val json = try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub answered ${connection.responseCode}")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val release = try {
            parse(JSONObject(json))
        } catch (e: org.json.JSONException) {
            throw IOException("Unexpected answer from GitHub", e)
        } ?: return@withContext null
        release.takeIf { isNewer(it.version, installedVersion(context)) }
    }

    /**
     * Downloads the APK into the app's cache, reporting progress from 0 to 1 (or -1 when
     * the size is unknown). Cancelling the calling coroutine stops it and removes the file.
     */
    suspend fun download(context: Context, release: Release, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            // Only one update file is ever kept, under a fixed name: the version comes from the
            // web and never goes into a path.
            clearDownloads(context)
            val file = File(updatesDir(context).apply { mkdirs() }, "Recorder.apk")
            val connection = open(release.apkUrl)
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("Download answered ${connection.responseCode}")
                }
                val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.sizeBytes
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var lastShown = -1
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            val percent = if (total > 0) (done * 100 / total).toInt() else -1
                            if (percent != lastShown) {
                                lastShown = percent
                                onProgress(if (total > 0) percent / 100f else -1f)
                            }
                        }
                    }
                }
                file
            } catch (e: Throwable) {
                file.delete()
                throw e
            } finally {
                connection.disconnect()
            }
        }

    /**
     * Removes downloaded update files. Called when a new process starts, i.e. after an update
     * has installed (or was abandoned), so an old APK never sits in the cache. Blocking.
     */
    fun clearDownloads(context: Context) {
        updatesDir(context).listFiles()?.forEach { it.delete() }
    }

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    /** Android asks once whether Recorder may install apps; until then installing is refused. */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "No screen for the install permission", e)
        }
    }

    /** Opens Android's installer on the downloaded file. */
    fun install(context: Context, file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(intent)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open the installer", e)
            false
        }
    }

    /** Numeric comparison, so 1.10 is newer than 1.9. A leading "v" is ignored. */
    fun isNewer(candidate: String, installed: String): Boolean {
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parts(version: String): List<Int> =
        version.trim().removePrefix("v").split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    private fun parse(json: JSONObject): Release? {
        val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name.endsWith(".apk") && url.startsWith("https://")) {
                return Release(tag.removePrefix("v"), url, asset.optLong("size", 0))
            }
        }
        return null
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Recorder-Android")
    }
}
