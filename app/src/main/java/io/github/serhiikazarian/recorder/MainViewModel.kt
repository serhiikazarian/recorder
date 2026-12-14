package io.github.serhiikazarian.recorder

import android.app.Application
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.serhiikazarian.recorder.ui.UpdateUi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(private val app: Application, private val kept: SavedStateHandle) : AndroidViewModel(app) {

    /** What the list shows: the saved recordings under any take still being saved. Null until the first load. */
    var recordings by mutableStateOf<List<Recording>?>(null)
        private set

    /** The saved recordings as last read; null until the first load finishes. */
    private var saved: List<Recording>? = null

    /**
     * Takes still being written out after Stop, and copies being made, by id ([Recordings.saving]): each is listed
     * meanwhile, so its card can come down while it is saved. One stays until the list has been read again after
     * its end, so its card never leaves and comes back.
     */
    private var beingSaved by mutableStateOf(emptyMap<Long, Recording>())

    /** The recordings listed ahead of their files, a copy or a take: each drops in when first shown. */
    val listedAhead: Set<Long>
        get() = beingSaved.keys

    /** Recordings being deleted leave the list at once, before their files have gone. */
    private val deletes = Deletes()

    val player = Player(app)
    private val sounds = (app as RecorderApp).sounds

    private var refreshJob: Job? = null
    private var preloadJob: Job? = null
    private var hearingJob: Job? = null

    /**
     * Whether the screen is in view. Out of view, other apps' audio files coming and going are not followed:
     * the list is read afresh when the screen comes back ([cameIntoView]).
     */
    private var inView = false

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (inView) refresh(debounce = true)
        }
    }

    init {
        app.contentResolver.registerContentObserver(Recordings.collection, true, observer)
        viewModelScope.launch {
            // Only a recording starting or ending changes the list; pause and resume do not.
            Recorder.state
                .map { (it as? RecState.Active)?.uri }
                .distinctUntilChanged()
                .collect { writing ->
                    // The microphone and the speaker should not run at the same time; an overdub's
                    // backing is the service's own.
                    if (writing != null) player.close()
                    refresh(debounce = false)
                }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { SoundTags.load(app) }
            SoundTags.heard.collect { show() }
        }
        viewModelScope.launch {
            Recordings.saving.collect { now ->
                val ended = beingSaved.keys.any { it !in now }
                listAhead(now)
                if (ended) refresh()
            }
        }
    }

    /** Lists these cards ahead of their files; each stays until the list is read again after its saving ends. */
    private fun listAhead(cards: Map<Long, Recording>) {
        beingSaved = beingSaved + cards
        show()
    }

    /** The screen is in view: the list is read afresh, since changes were not followed while it was not. */
    fun cameIntoView() {
        inView = true
        player.inView(shown = true)
        // At a fresh start the first read is already under way (see init): a second one beside it would only
        // keep the list waiting.
        if (saved != null) refresh()
    }

    fun wentOutOfView() {
        inView = false
        player.inView(shown = false)
    }

    /** Puts the list on screen: a bookmark still being written shows as asked, not as the file still has it. */
    private fun show() {
        recordings = saved?.let { all ->
            withSaving(all.filterNot { deletes.hides(it.id) }, beingSaved.values).withWishes().withHeard()
        }
    }

    fun refresh(debounce: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (debounce) delay(200)
            // Shared storage can be briefly unavailable (just after boot, while the system's
            // media service restarts). Keep what is on screen and try again shortly.
            while (true) {
                val writing = (Recorder.state.value as? RecState.Active)?.uri
                // Takes whose saving ended before this read: published by now, if they could be, so it finds them.
                val over = beingSaved.keys.filterNot(Recordings::isSaving)
                // Deletes that ended before this read: it tells which of them worked.
                val deleted = deletes.over()
                val loaded = withContext(Dispatchers.IO) {
                    try {
                        Recordings.list(app, exclude = writing)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Could not list recordings", e)
                        null
                    }
                }
                if (loaded != null) {
                    saved = loaded
                    beingSaved = beingSaved - over
                    deletes.settled(deleted)
                    show()
                    preloadWaveforms()
                    break
                }
                if (saved == null) {
                    saved = emptyList()
                    show()
                }
                delay(2_000)
            }
        }
    }

    /**
     * Prepares the Trim window's waveforms quietly, a moment after the list has loaded, so Trim
     * rarely has to wait for one, and hears what each new recording sounds like ([SoundTags]).
     * One pass of each at a time; a pass picks up recordings that arrive meanwhile.
     */
    private fun preloadWaveforms() {
        preloadJob = quietly(preloadJob) { Waveforms.preload(app) { saved.orEmpty() } }
        hearingJob = quietly(hearingJob) { SoundTags.listen(app) { saved.orEmpty() } }
    }

    private fun quietly(running: Job?, pass: suspend () -> Unit): Job = running?.takeIf { it.isActive }
        ?: viewModelScope.launch {
            delay(PRELOAD_DELAY_MS)
            pass()
        }

    fun rename(recording: Recording, name: String) {
        if (!usable(recording)) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Recordings.rename(app, recording, name) }
            if (!ok) Recorder.notify(app, R.string.error_rename)
            refresh()
        }
    }

    private val bookmarkWrites = BookmarkWrites()

    /**
     * Bookmarks a recording or takes the bookmark off; the list shows it at once, before the file is
     * marked. One write at a time per recording, always of the newest wish, so quick taps end as the
     * last one asked.
     */
    fun toggleBookmark(recording: Recording) {
        val on = !recording.bookmarked
        val startWriter = bookmarkWrites.want(recording.id, on)
        show()
        if (on) sounds.ding()
        if (!startWriter) return // the write under way picks up the new wish when it ends
        viewModelScope.launch {
            var failed = false
            while (true) {
                val wanted = bookmarkWrites.next(recording.id) ?: break
                val ok = withContext(Dispatchers.IO) { Recordings.bookmark(app, recording.uri, wanted) }
                if (!ok) failed = true
                bookmarkWrites.written(recording.id, wanted)
            }
            if (failed) Recorder.notify(app, R.string.error_bookmark)
            refresh()
        }
    }

    /** This list as the user asked it to be, bookmarks not yet written included. */
    private fun List<Recording>.withWishes() =
        map { r -> bookmarkWrites.wish(r.id)?.let { r.copy(bookmarked = it) } ?: r }

    /** Each recording's tag: an overdub's own, or what it was heard as. */
    private fun List<Recording>.withHeard() = SoundTags.heard.value.let { heard ->
        map { r ->
            val tag = if (r.overdub) SoundTag.OVERDUB else heard[waveformKey(r.id, r.durationMs)]
            tag?.let { r.copy(heard = it) } ?: r
        }
    }

    /**
     * False, with a word to the user, while [recording] is being trimmed or is still being saved: playing,
     * copying, sharing, renaming, deleting or overdubbing it would read a half-written file.
     */
    fun usable(recording: Recording): Boolean {
        val busy = when {
            Trims.isTrimming(recording.id) -> R.string.busy_trimming
            Recordings.isSaving(recording.id) -> R.string.state_saving
            else -> return true
        }
        Recorder.notify(app, busy)
        return false
    }

    /**
     * Copies [recording]. The copy's card is listed from the start, so it drops into the list like a new take,
     * coming down slowly for as long as a big one takes to copy.
     */
    fun copy(recording: Recording) {
        if (!usable(recording)) return
        val name = app.getString(R.string.copy_name, recording.name)
        // Not the screen's job: a copy once begun is finished, or cleared away, even if the screen closes.
        appScope.launch(Dispatchers.Main) {
            val copy = withContext(Dispatchers.IO) { Recordings.startCopy(app, recording, name) }
            // Listed here, before any sound is copied: however quick the copying, its card is seen arriving.
            if (copy != null) listAhead(mapOf(copy.id to copy))
            val ok = copy != null && withContext(Dispatchers.IO) { Recordings.finishCopy(app, recording, copy.uri) }
            if (!ok) Recorder.notify(app, R.string.error_copy)
            refresh()
        }
    }

    fun trim(recording: Recording, startMs: Long, endMs: Long) {
        if (!usable(recording)) return
        // The file is about to be rewritten under the player.
        if (recording.id == player.currentId) player.close()
        // Runs on, and keeps the recording shut, even if this screen closes before it is done.
        val trimmed = Trims.trimInBackground(app, recording.uri, startMs, endMs)
        viewModelScope.launch {
            val ok = trimmed.await()
            if (!ok) Recorder.notify(app, R.string.error_trim)
            refresh()
        }
    }

    /**
     * Starts a new recording with [recording] playing quietly underneath. The recording service
     * plays it, so the two carry on together when the app is left, and pause and end together.
     */
    fun overdub(recording: Recording) {
        // The list is hidden or locked while recording, so this is only a safeguard.
        if (Recorder.state.value is RecState.Active) return
        if (!usable(recording)) return
        val loop = recording.id in player.looped
        // Quiet before the microphone opens: cut off under it, a playing recording left a click that the voice's
        // gain then raised (Serj, 2.76).
        player.close()
        Recorder.overdub(app, recording, loop)
    }

    /** A drag on [recording]'s seek bar, at [ms]: playback holds while a fake scrub sound follows the finger. */
    fun scrub(recording: Recording, ms: Long) {
        player.hold()
        val fraction = ms.toFloat() / recording.durationMs.coerceAtLeast(1)
        val peaks = Waveforms.inMemory(recording)
        val loudness = peaks?.getOrNull((fraction * peaks.size).toInt().coerceAtMost(peaks.lastIndex))
        sounds.scrub(fraction, loudness ?: 1f)
    }

    /** Carries out [change] on [chosen] now: Android's yes, where one was needed, is given. */
    fun carryOut(change: Change, chosen: List<Recording>) {
        val one = chosen.firstOrNull() ?: return
        if (change.what != Change.What.DELETE) Recordings.allow(chosen)
        when (change.what) {
            Change.What.BOOKMARK -> toggleBookmark(one)
            Change.What.RENAME -> rename(one, change.name)
            Change.What.TRIM -> trim(one, change.startMs, change.endMs)
            Change.What.DELETE -> delete(chosen)
            Change.What.FINISH_TRIM -> Trims.answerStuck(app, yes = true)
        }
    }

    /**
     * Keeps [change] until Android's prompt for it answers ([answered]), in the screen's saved state: a screen rebuilt
     * meanwhile (the phone turned, dark mode, the app cleared from memory under the prompt) still carries it out.
     */
    fun await(change: Change) {
        kept[KEY_WAITING] = change.toBundle()
    }

    /** Android's prompt answered: on a yes, the change waiting for it is carried out, once the list is read. */
    fun answered(yes: Boolean) {
        val change = kept.remove<Bundle>(KEY_WAITING)?.let(Change::from) ?: return
        if (!yes) {
            if (change.what == Change.What.FINISH_TRIM) Trims.answerStuck(app, yes = false)
            return
        }
        viewModelScope.launch { carryOut(change, listed().filter { it.id in change.ids }) }
    }

    /** The recordings, once the list is read. */
    suspend fun listed(): List<Recording> = snapshotFlow { recordings }.filterNotNull().first()

    /** Each number of the countdown before recording clicks. */
    fun countdownTick() = sounds.click()

    fun delete(chosen: List<Recording>) {
        // One being trimmed or still being saved stays; the rest go.
        val recordings = chosen.filterNot { Trims.isTrimming(it.id) || Recordings.isSaving(it.id) }
        if (recordings.size < chosen.size) {
            val saving = chosen.any { Recordings.isSaving(it.id) }
            Recorder.notify(app, if (saving) R.string.state_saving else R.string.busy_trimming)
        }
        if (recordings.isEmpty()) return
        if (recordings.any { it.id == player.currentId }) player.close()
        // The rows go at once, with their sound: many files take a while to delete. One that could not be
        // deleted comes back with the read below.
        val ids = recordings.mapTo(HashSet()) { it.id }
        deletes.begin(ids)
        show()
        sounds.whoosh()
        viewModelScope.launch {
            // Each file is tried even if an earlier one fails; one message covers them all.
            val failed = withContext(Dispatchers.IO) {
                // One Android's own prompt has deleted already counts as deleted.
                recordings.count { !Recordings.delete(app, it.uri) && Recordings.exists(app, it.uri) != false }
            }
            if (failed > 0) Recorder.notify(app, R.string.error_delete)
            deletes.end(ids)
            refresh()
        }
    }

    /*
     * Updates live here rather than in the activity, so turning the phone or switching
     * dark mode does not cancel a download or close the dialog.
     */

    /** What the update dialog shows; null when it is closed. */
    var update by mutableStateOf<UpdateUi?>(null)
        private set

    /** Downloaded and waiting for the screen to hand it to Android's installer. */
    var readyApk by mutableStateOf<File?>(null)
        private set

    private var updateJob: Job? = null

    fun checkForUpdates() {
        if (!Updater.ENABLED) return
        updateJob?.cancel()
        update = UpdateUi.Checking
        updateJob = viewModelScope.launch {
            val installed = Updater.installedVersion(app)
            update = try {
                val release = Updater.check(app)
                if (release != null) UpdateUi.Available(release, installed) else UpdateUi.UpToDate(installed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                UpdateUi.Failed(R.string.update_check_failed)
            }
        }
    }

    fun downloadUpdate(release: Release) {
        updateJob?.cancel()
        update = UpdateUi.Downloading(release, 0f)
        updateJob = viewModelScope.launch {
            val file = try {
                Updater.download(app, release) { progress ->
                    // Called on the download thread; the dialog's state belongs to the main one.
                    viewModelScope.launch {
                        if (update is UpdateUi.Downloading) update = UpdateUi.Downloading(release, progress)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed", e)
                update = UpdateUi.Failed(R.string.update_download_failed)
                return@launch
            }
            readyApk = file
            // Until Recorder may install apps, the dialog asks for that; the screen installs
            // as soon as it comes back allowed.
            update =
                if (Updater.canInstall(app)) UpdateUi.Downloading(release, 1f) else UpdateUi.NeedsPermission(release)
        }
    }

    /** The screen opened the installer on [readyApk], or failed to. */
    fun installStarted(ok: Boolean) {
        readyApk = null
        update = if (ok) null else UpdateUi.Failed(R.string.update_install_failed)
    }

    fun closeUpdate() {
        updateJob?.cancel()
        updateJob = null
        readyApk = null
        update = null
    }

    override fun onCleared() {
        app.contentResolver.unregisterContentObserver(observer)
        player.close()
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val PRELOAD_DELAY_MS = 1_500L
        const val KEY_WAITING = "waiting"
    }
}

/** A change to recordings, kept as data while it waits on Android's prompt ([MainViewModel.await]). */
class Change(val what: What, val ids: List<Long>, val name: String = "", val startMs: Long = 0, val endMs: Long = 0) {
    enum class What { BOOKMARK, RENAME, TRIM, DELETE, FINISH_TRIM }

    fun toBundle() = Bundle().apply {
        putString(KEY_WHAT, what.name)
        putLongArray(KEY_IDS, ids.toLongArray())
        putString(KEY_NAME, name)
        putLong(KEY_START, startMs)
        putLong(KEY_END, endMs)
    }

    companion object {
        private const val KEY_WHAT = "what"
        private const val KEY_IDS = "ids"
        private const val KEY_NAME = "name"
        private const val KEY_START = "start"
        private const val KEY_END = "end"

        fun from(kept: Bundle) = Change(
            what = What.valueOf(kept.getString(KEY_WHAT) ?: What.BOOKMARK.name),
            ids = kept.getLongArray(KEY_IDS)?.toList().orEmpty(),
            name = kept.getString(KEY_NAME).orEmpty(),
            startMs = kept.getLong(KEY_START),
            endMs = kept.getLong(KEY_END),
        )
    }
}

/**
 * The list with the takes still [beingSaved] first, newest on top; one already among the [saved] is not listed
 * twice: its saved self has taken its place, in the same row.
 */
internal fun withSaving(saved: List<Recording>, beingSaved: Collection<Recording>): List<Recording> {
    if (beingSaved.isEmpty()) return saved
    val listed = saved.mapTo(HashSet()) { it.id }
    return beingSaved.filter { it.id !in listed }.sortedByDescending { it.addedAtMs } + saved
}

/**
 * Recordings being deleted, by id: hidden from the list from the tap, so the rows leave at once however long
 * the files take to go. One is shown again only by a read of the list begun after its delete ended: such a
 * read tells whether the file went, while an earlier one may still list a file that is about to go. Main
 * thread only.
 */
internal class Deletes {
    /** Hidden from the list. */
    private var hidden = emptySet<Long>()

    /** Of those, the ones whose delete has ended, worked or not. */
    private var ended = emptySet<Long>()

    /** The delete of [ids] starts. */
    fun begin(ids: Set<Long>) {
        hidden = hidden + ids
    }

    /** The delete of [ids] is over, worked or not. */
    fun end(ids: Set<Long>) {
        ended = ended + ids
    }

    /** The deletes over by now: ask before reading the list, and hand to [settled] once it is read. */
    fun over(): Set<Long> = ended

    /** A list read after the deletes [over] ended is in: those are no longer hidden. */
    fun settled(over: Set<Long>) {
        hidden = hidden - over
        ended = ended - over
    }

    /** Whether recording [id] is kept out of the list. */
    fun hides(id: Long): Boolean = id in hidden
}

/**
 * Bookmark writes, one at a time per recording: taps while one is being written only change the
 * wish, and the writer goes round again until the file holds the newest one. Main thread only.
 */
internal class BookmarkWrites {
    /** The newest wish for each recording not yet written, by id. */
    private val wanted = HashMap<Long, Boolean>()

    /** Recordings with a write under way. */
    private val writing = HashSet<Long>()

    /** Notes a tap. True when no write is under way for [id], so the caller starts one. */
    fun want(id: Long, on: Boolean): Boolean {
        wanted[id] = on
        return writing.add(id)
    }

    /** What to write next for [id]; null when the file holds the newest wish, and the writer stops. */
    fun next(id: Long): Boolean? = wanted[id] ?: run {
        writing.remove(id)
        null
    }

    /** [on] was written (or tried) for [id]; the wish goes unless a newer tap changed it meanwhile. */
    fun written(id: Long, on: Boolean) {
        if (wanted[id] == on) wanted.remove(id)
    }

    /** The newest wish for [id] not yet written, if any. */
    fun wish(id: Long): Boolean? = wanted[id]
}
