package io.github.serhiikazarian.recorder

/*
 * The crash-safety rules for recordings and trims, kept apart from Android so tests can run them
 * with failures injected: a journal write that does not stick, a file that cannot be read right now,
 * a delete that does not happen. Recordings supplies the real steps.
 */

/** What is still owed to a recording file, should the process die before it is done. */
internal enum class Step {
    /** Being recorded: if the process dies, the file may have no index. */
    RECORDING,

    /** Recorded and stopped properly; still to be marked finished (published). */
    PUBLISH,

    /** Discarded, or never got any sound: still to be removed. */
    DELETE,
}

/** What a look at a recording file found. */
internal enum class FileState {
    /** Opens and has a length. */
    PLAYABLE,

    /** Opens, but holds no playable sound (a recording cut off before its index was written). */
    BROKEN,

    /** MediaStore confirms it is not there. */
    MISSING,

    /** Could not tell right now (storage mounting, the media service restarting): leave it be. */
    UNKNOWN,
}

/**
 * Every file with a [Step] still owed, by uri, written down before the step is risky and crossed
 * out only once it is done. [load] reads the saved text; [save] writes it (null for none) and
 * reports whether it reached the disk. One entry per file, so a new recording never pushes out an
 * older one that is still unfinished.
 */
internal class Journal(private val load: () -> String?, private val save: (String?) -> Boolean) {
    fun all(): Map<String, Step> = decodeJournal(load())

    /** Notes [step] for [uri], writing only if it changes. False when the note did not reach the disk. */
    fun set(uri: String, step: Step): Boolean = synchronized(this) {
        val now = all()
        if (now[uri] == step) true else write(now + (uri to step))
    }

    /** Crosses [uri] out. False when that did not reach the disk; the entry is then tried again later. */
    fun clear(uri: String): Boolean = synchronized(this) {
        val now = all()
        if (uri !in now) true else write(now - uri)
    }

    private fun write(entries: Map<String, Step>) = save(encodeJournal(entries).ifEmpty { null })
}

internal fun encodeJournal(entries: Map<String, Step>): String =
    entries.entries.joinToString("\n") { (uri, step) -> "${step.name} $uri" }

/** Unknown or damaged lines are skipped, never fatal. */
internal fun decodeJournal(text: String?): Map<String, Step> {
    if (text.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, Step>()
    for (line in text.lineSequence()) {
        val step = Step.entries.firstOrNull { line.startsWith(it.name + " ") } ?: continue
        val uri = line.substring(step.name.length + 1)
        if (uri.isNotBlank()) result[uri] = step
    }
    return result
}

/** The real work [settle] may need for one file. */
internal interface FileOps {
    /** Opens the file and reads its length. */
    fun look(): FileState

    /** Whether MediaStore still lists it (pending or not); null when it cannot tell. */
    fun exists(): Boolean?

    fun publish(): Boolean

    fun delete(): Boolean
}

/**
 * Finishes what [step] says is owed to a file. True when nothing is owed any more and its journal
 * entry may go; false keeps the entry for the next start. Nothing is deleted on a guess: only a file
 * that is discarded or opens and plays nothing, and a delete counts only once the file is confirmed gone.
 * A file that was stopped properly is never deleted, whatever it looks like.
 */
internal fun settle(step: Step, file: FileOps): Boolean {
    if (step == Step.DELETE) return deleteConfirmed(file)
    return when (file.look()) {
        FileState.MISSING -> true
        FileState.UNKNOWN -> false
        FileState.PLAYABLE -> file.publish()
        FileState.BROKEN -> if (step == Step.PUBLISH) file.publish() else deleteConfirmed(file)
    }
}

/** Deletes, then believes it only if the file is confirmed gone. */
internal fun deleteConfirmed(file: FileOps): Boolean = file.delete() || file.exists() == false

/** The real work of a trim, for [trimInSteps]. Each step throws when it fails. */
internal interface TrimOps {
    /** Writes the kept part into the spare file. */
    fun cut()

    /** Writes down the trim note. False when it did not reach the disk. */
    fun note(): Boolean

    /** Overwrites the recording with the spare file. */
    fun copyBack()

    /** Crosses the note out. False when that did not reach the disk. */
    fun clearNote(): Boolean

    /** Removes the spare file. */
    fun dropCut()
}

/**
 * A trim in the only order that never loses the recording: the cut is made and the note that
 * points to it is safely on disk before the recording is touched; the spare file goes only once the
 * recording is rewritten and the note is crossed out. A failure before the overwrite leaves the
 * recording as it was; one after it leaves the note and the spare, so the next start finishes it.
 * True when the recording was trimmed.
 */
internal fun trimInSteps(ops: TrimOps): Boolean {
    try {
        ops.cut()
    } catch (e: Exception) {
        ops.dropCut()
        throw e
    }
    if (!ops.note()) {
        ops.dropCut()
        error("The trim note did not reach the disk; the recording is untouched")
    }
    ops.copyBack()
    // Rewritten. Should crossing the note out fail, the spare stays with it: finishing again is harmless.
    if (ops.clearNote()) ops.dropCut()
    return true
}

/** The real work of finishing a trim the process died in, for [finishTrim]. */
internal interface InterruptedTrimOps {
    /** Whether the spare file is there with something in it. */
    fun cutReady(): Boolean

    /** Overwrites the recording with the spare file; throws FileNotFoundException if it cannot open it. */
    fun copyBack()

    /** Whether MediaStore still lists the recording; null when it cannot tell. */
    fun targetExists(): Boolean?
}

/**
 * Finishes an interrupted trim. True when the note may be crossed out: the recording is rewritten,
 * or confirmed gone, or the spare is missing so there is nothing to finish it with. False keeps the
 * note and the spare for the next try, also when the recording only seems to be missing.
 */
internal fun finishTrim(ops: InterruptedTrimOps): Boolean {
    if (!ops.cutReady()) return true
    return try {
        ops.copyBack()
        true
    } catch (e: java.io.FileNotFoundException) {
        ops.targetExists() == false
    } catch (e: Exception) {
        false
    }
}
