package io.github.serhiikazarian.recorder

import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * The crash-safety rules for recordings and trims, kept apart from Android so tests can run them
 * with failures injected: a journal write that does not stick, a file that cannot be read right now,
 * a delete that does not happen. Takes and Trims supply the real steps.
 */

/** How much of a stopped take's end is left out of its recording: the Stop tap's knock (Serj, 2.93). */
private const val STOP_CUT_MS = 200L

/**
 * How far a recording's file may differ in length from the length its card was listed with and still be the same
 * sound: an encoder's padding (an overdub's or Music mode's .m4a plays some 50 ms longer than its sound), a cut
 * rounded to the nearest frame.
 */
private const val SAME_SOUND_MS = 250L

/** How far a written file may differ in length from what it should play: this... */
private const val LENGTH_SLACK_MS = 1_000L

/** ...plus this share of the length: one fiftieth. */
private const val LENGTH_SLACK_SHARE = 50

/**
 * Whether a file just written, playing [writtenMs], is as long as it should be, [expectedMs]: only then may it take
 * the place of what it was written from (a raw take, or the recording a trim rewrites). An unreadable one plays 0,
 * and never agrees, however short it should be.
 */
internal fun lengthAgrees(writtenMs: Long, expectedMs: Long): Boolean =
    writtenMs > 0 && abs(writtenMs - expectedMs) <= LENGTH_SLACK_MS + expectedMs / LENGTH_SLACK_SHARE

/**
 * How long a recording's card says it is: [listedMs], what it was listed with from Stop ([Recordings.listAsSaving]),
 * while its file, [fileMs] long, is the same sound ([SAME_SOUND_MS]); else, or never listed so (0), the file's. One
 * length from Stop on, so a card never jumps a second as its file lands (Serj, 5.34: "I never wanna see something
 * like this ever again").
 */
internal fun shownLength(listedMs: Long, fileMs: Long): Long =
    if (listedMs > 0 && abs(fileMs - listedMs) <= SAME_SOUND_MS) listedMs else fileMs

/** How long a trim of a recording [lengthMs] long that keeps [startMs]..[endMs] plays: its end, or the recording's. */
internal fun keptMs(lengthMs: Long, startMs: Long, endMs: Long): Long = minOf(endMs, lengthMs) - startMs

/** What is still owed to a recording file, should the process die before it is done. */
internal enum class Step {
    /** Being recorded: if the process dies, its sound so far is in its raw take ([RawState]). */
    RECORDING,

    /** Recorded and stopped properly; still to be written out and marked finished (published). */
    PUBLISH,

    /** Discarded, or never got any sound: still to be removed. */
    DELETE,
}

/** How a take ended, which decides how much of it its recording keeps ([kept]). */
internal enum class TakeEnd {
    /** Stopped properly: all but the Stop tap's knock ([keptOnStop]). */
    STOPPED,

    /** Closed properly after the recorder gave up on its own: every frame it has. */
    GAVE_UP,

    /** Cut off, by a kill or the recorder failing: every frame it has. */
    CUT_OFF,
    ;

    /** Of [frames] at [perSecond] frames a second, how many the recording keeps. */
    fun kept(frames: Long, perSecond: Double): Long = if (this == STOPPED) keptOnStop(frames, perSecond) else frames

    companion object {
        /** How a take left owed at [step] ended, as far as a later start can tell: noted if the recorder [gaveUp]. */
        fun at(step: Step, gaveUp: Boolean) = when {
            step != Step.PUBLISH -> CUT_OFF
            gaveUp -> GAVE_UP
            else -> STOPPED
        }
    }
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
 * What the raw take kept beside a recording holds: its sound exactly as it came in, written while recording in a
 * form that is whole at every moment (see Adts.kt). The recording's own file is made from it afterwards.
 */
internal enum class RawState {
    /** No raw take: recorded straight into its file, as before 2.03 or where the phone refuses a raw take. */
    NONE,

    /** A raw take without one whole frame of sound: nothing was captured. */
    EMPTY,

    /** Sound to make the recording from. */
    SOUND,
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
    /** What its raw take holds. */
    fun raw(): RawState

    /**
     * Writes the file from its raw take. False when that cannot be done right now. Never over a file already
     * published: that one is finished, and may have been trimmed since.
     */
    fun build(): Boolean

    /** Removes the raw take. False while it is still there. */
    fun dropRaw(): Boolean

    /** Opens the file and reads its length. */
    fun look(): FileState

    /** Whether MediaStore still lists it (pending or not); null when it cannot tell. */
    fun exists(): Boolean?

    fun publish(): Boolean

    fun delete(): Boolean
}

/** What [FileOps.build] does with a take's file ([buildInto]). */
internal enum class BuildInto {
    /** Already a saved recording, perhaps trimmed since: never written over. */
    KEEP,

    /** MediaStore cannot tell right now: tried again later. */
    WAIT,

    /** Confirmed gone (Android removes an unfinished file after a week), or the plain way's WAV: a new file. */
    NEW_FILE,

    /** Written into the file it was recorded for. */
    OWN_FILE,
}

/**
 * Where a take's sound is written, by whether its file is still [pending] (null: MediaStore cannot tell) and, asked
 * only then, whether MediaStore still lists it ([exists]). The plain way's WAV ([plainWav]) may not be what the file
 * was named for, so it gets one of its own.
 */
internal fun buildInto(pending: Boolean?, plainWav: Boolean, exists: () -> Boolean?): BuildInto = when (pending) {
    false -> BuildInto.KEEP
    null -> if (exists() == false) BuildInto.NEW_FILE else BuildInto.WAIT
    true -> if (plainWav) BuildInto.NEW_FILE else BuildInto.OWN_FILE
}

/** What [FileOps.build] writes a take's file from, once what was written ahead did not finish it ([mayFinishAhead]). */
internal enum class WriteFrom {
    /** The plain way: the WAV take as it is, unchecked, unmixed and unraised. */
    PLAIN_WAV,

    /** The plain way: the AAC take's frames, unchecked. */
    PLAIN_RAW,

    /** An overdub's or a Music mode take's mix ([Mixdown]). */
    MIX,

    WAV,
    RAW,
}

/** The plain way first, then a [mix] over the [wav] take it is made from, then the WAV take, then the AAC take. */
internal fun writeFrom(plain: Boolean, mix: Boolean, wav: Boolean): WriteFrom = when {
    plain && wav -> WriteFrom.PLAIN_WAV
    plain -> WriteFrom.PLAIN_RAW
    mix -> WriteFrom.MIX
    wav -> WriteFrom.WAV
    else -> WriteFrom.RAW
}

/** Whether what was written while recording ([SaveAhead]) may finish the file: never the plain way, nor a new file. */
internal fun mayFinishAhead(plain: Boolean, ownFile: Boolean): Boolean = !plain && ownFile

/**
 * Finishes what [step] says is owed to a file. True when nothing is owed any more and its journal
 * entry may go; false keeps the entry for the next start. Nothing is deleted on a guess: only a file
 * that is discarded, has an empty raw take, or opens and plays nothing; and a delete counts only once the
 * file is confirmed gone. A raw take with sound in it is the recording: the file is made from it, however the
 * recording ended, and the raw take goes only once that file is published.
 */
internal fun settle(step: Step, file: FileOps): Boolean {
    if (step == Step.DELETE) return deleteConfirmed(file) && file.dropRaw()
    return when (file.raw()) {
        RawState.SOUND -> file.build() && file.publish() && file.dropRaw()
        RawState.EMPTY -> deleteConfirmed(file) && file.dropRaw()
        RawState.NONE -> settleWithoutRaw(step, file)
    }
}

/**
 * [settle] for a file recorded straight into, with no raw take. One left mid-recording has no index, so it is
 * removed if it plays nothing; one that was stopped properly is never deleted, whatever it looks like.
 */
private fun settleWithoutRaw(step: Step, file: FileOps): Boolean = when (file.look()) {
    FileState.MISSING -> true
    FileState.UNKNOWN -> false
    FileState.PLAYABLE -> file.publish()
    FileState.BROKEN -> if (step == Step.PUBLISH) file.publish() else deleteConfirmed(file)
}

/**
 * Of a stopped take [frames] long, at [perSecond] frames a second, how many its recording keeps: all but the last
 * [STOP_CUT_MS], unless that would leave no more than it cuts.
 */
internal fun keptOnStop(frames: Long, perSecond: Double): Long {
    val cut = stopCut(perSecond)
    return if (frames > 2 * cut) frames - cut else frames
}

/**
 * Of a take still recording, [frames] long so far at [perSecond] frames a second, how many may be written into its
 * file ahead of Stop ([SaveAhead]): never one that [keptOnStop] could leave out, however long the take goes on.
 */
internal fun aheadOfStop(frames: Long, perSecond: Double): Long = (frames - stopCut(perSecond)).coerceAtLeast(0)

/** How many frames [STOP_CUT_MS] is, at [perSecond] frames a second. */
private fun stopCut(perSecond: Double): Long = (STOP_CUT_MS * perSecond / 1000).roundToLong()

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
 * recording as it was; one during or after it leaves the note and the spare, so the next start finishes it (one
 * during it throws [HalfTrimmed]). True when the recording was trimmed.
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
    try {
        ops.copyBack()
    } catch (e: Exception) {
        throw HalfTrimmed(e)
    }
    // Rewritten. Should crossing the note out fail, the spare stays with it: finishing again is harmless.
    if (ops.clearNote()) ops.dropCut()
    return true
}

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

/** A trim that failed while it overwrote the recording ([trimInSteps]): the note and the spare stay to finish it. */
internal class HalfTrimmed(cause: Exception) : Exception(cause)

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

/**
 * Finishes the interrupted trims that [notes] (each recording's, by key; null where unreadable) point to and [chosen]
 * picks, each by [finish] ([finishTrim]), crossing out by [crossOut] the note of each one finished. An unreadable note
 * points to nothing and is crossed out. The notes left: unfinished, unchosen, or not crossed out, their spares kept.
 * One recording's trim waiting for the user's yes holds up no other's.
 */
internal fun finishNotes(
    notes: Map<String, TrimNote?>,
    chosen: (TrimNote) -> Boolean,
    finish: (TrimNote) -> Boolean,
    crossOut: (String) -> Boolean,
): Map<String, TrimNote?> = notes.filterNot { (key, note) ->
    (note == null || chosen(note) && finish(note)) && crossOut(key)
}

/** Of the spare files named [spares], those no note left in [notes] points to: never the one copy of a cut. */
internal fun sparesToDrop(spares: List<String>, notes: Collection<TrimNote?>): List<String> =
    spares.filter { name -> notes.none { it?.cutName == name } }
