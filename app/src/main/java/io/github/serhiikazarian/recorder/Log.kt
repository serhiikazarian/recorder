package io.github.serhiikazarian.recorder

import android.os.Build
import java.io.File
import java.time.Instant

/** How long the kept log may grow, in characters, before its older half is let go: small enough to share as text. */
internal const val MAX_LOG_CHARS = 48_000

/**
 * The app's log. Every warning and error goes to Android's own log, as ever, and into a small file in the app's
 * storage, so that what went wrong on the phone can be shared from ⋮ > Error log: Android's own cannot be read there.
 * Named as Android's, with its calls, so every file logs as it always did. It stays on the phone until shared. Any
 * thread.
 */
internal object Log {
    private var file: File? = null

    /** Keeps the log in [dir] from now on. Once, as the app starts. */
    @Synchronized
    fun keepIn(dir: File) {
        file = File(dir, "errors.log")
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        android.util.Log.w(tag, message, error)
        keep("W", tag, message, error)
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        android.util.Log.e(tag, message, error)
        keep("E", tag, message, error)
    }

    /** What is kept, newest last, under a line that says which app and phone it is from. */
    @Synchronized
    fun kept(): String {
        val phone = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"
        val lines = try {
            file?.takeIf { it.exists() }?.readText().orEmpty()
        } catch (e: Exception) {
            "The log could not be read: $e\n"
        }
        return "Recorder ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), $phone\n$lines"
    }

    @Synchronized
    private fun keep(level: String, tag: String, message: String, error: Throwable?) {
        val file = file ?: return
        try {
            val line = "${Instant.now()} $level/$tag: $message\n" + error?.stackTraceToString().orEmpty()
            // Mostly it only grows; the older half goes once in a long while.
            if (file.length() < MAX_LOG_CHARS) return file.appendText(line)
            file.writeText(newestLog(file.readText(), line))
        } catch (e: Exception) {
            // The log is never worth a failure of its own.
        }
    }
}

/**
 * The log [kept] so far with [line] added: once past [max] characters, without its older half, from a line's start.
 * Pure, so it is tested.
 */
internal fun newestLog(kept: String, line: String, max: Int = MAX_LOG_CHARS): String {
    val all = kept + line
    return if (all.length <= max) all else all.takeLast(max / 2).substringAfter('\n')
}
