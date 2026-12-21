package io.github.serhiikazarian.recorder

import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The crash-safety rules, run with failures injected: journal writes that do not stick, files that
 * cannot be read right now, deletes that do not happen, a process that dies between two steps.
 */
class RecoveryTest {
    /** A journal over a string, whose writes can be made to fail. */
    private class Disk {
        var text: String? = null
        var failing = false
        val journal = Journal(
            load = { text },
            save = { new ->
                if (!failing) text = new
                !failing
            },
        )
    }

    private class FakeFile(
        val state: FileState,
        val deletable: Boolean = true,
        val publishable: Boolean = true,
        var raw: RawState = RawState.NONE,
        val buildable: Boolean = true,
    ) : FileOps {
        val did = mutableListOf<String>()
        var listed: Boolean? = state != FileState.MISSING

        override fun raw() = raw

        override fun build() = buildable.also { did += "build" }

        override fun dropRaw(): Boolean {
            did += "drop raw"
            raw = RawState.NONE
            return true
        }

        override fun look() = state

        override fun exists() = listed

        override fun publish() = publishable.also { did += "publish" }

        override fun delete() = deletable.also {
            did += "delete"
            if (it) listed = false
        }
    }

    @Test
    fun aStoppedTakeLeavesTheStopTapOutUnlessItIsBarelyLonger() {
        // A minute of WAV at 48 kHz: 0.2 s fewer frames.
        assertEquals(2_880_000L - 9_600, keptOnStop(2_880_000, 48_000.0))
        // A minute of AAC frames, 1,024 samples each: 9 fewer.
        assertEquals(2_812L - 9, keptOnStop(2_812, 48_000.0 / 1_024))
        // A take no longer than twice the cut keeps everything.
        assertEquals(19_200L, keptOnStop(19_200, 48_000.0))
    }

    @Test
    fun onlyAProperStopLeavesItsTapOut() {
        assertEquals(keptOnStop(2_812, 48_000.0 / 1_024), TakeEnd.STOPPED.kept(2_812, 48_000.0 / 1_024))
        assertEquals(2_812L, TakeEnd.CUT_OFF.kept(2_812, 48_000.0 / 1_024))
        // The recorder giving up on its own taps nothing: its last moments are sound, kept.
        assertEquals(2_812L, TakeEnd.GAVE_UP.kept(2_812, 48_000.0 / 1_024))
    }

    /** 5.25 and before rebuilt a take the recorder gave up on as stopped: its last 200 ms were left out. */
    @Test
    fun aLaterStartKeepsHowATakeEnded() {
        assertEquals(TakeEnd.STOPPED, TakeEnd.at(Step.PUBLISH, gaveUp = false))
        assertEquals(TakeEnd.GAVE_UP, TakeEnd.at(Step.PUBLISH, gaveUp = true))
        assertEquals(TakeEnd.CUT_OFF, TakeEnd.at(Step.RECORDING, gaveUp = false))
        assertEquals(TakeEnd.CUT_OFF, TakeEnd.at(Step.RECORDING, gaveUp = true))
    }

    @Test
    fun aSavedRecordingIsNeverWrittenOver() {
        var asked = 0
        val exists = {
            asked++
            true
        }
        assertEquals(BuildInto.KEEP, buildInto(pending = false, plainWav = false, exists = exists))
        assertEquals(BuildInto.KEEP, buildInto(pending = false, plainWav = true, exists = exists))
        assertEquals("MediaStore is asked again only when it could not tell", 0, asked)
    }

    @Test
    fun aNewFileIsMadeOnlyWhenTheOldOneIsConfirmedGoneOrThePlainWayNeedsIt() {
        assertEquals(BuildInto.OWN_FILE, buildInto(pending = true, plainWav = false) { null })
        assertEquals(BuildInto.NEW_FILE, buildInto(pending = true, plainWav = true) { null })
        assertEquals(BuildInto.NEW_FILE, buildInto(pending = null, plainWav = false) { false })
        // Cannot tell, or still listed though it could not say whether pending: left for later, whatever the way.
        for (plainWav in listOf(false, true)) {
            assertEquals(BuildInto.WAIT, buildInto(pending = null, plainWav = plainWav) { null })
            assertEquals(BuildInto.WAIT, buildInto(pending = null, plainWav = plainWav) { true })
        }
    }

    @Test
    fun aTakeIsWrittenThePlainWayFirstThenFromItsMix() {
        assertEquals(WriteFrom.PLAIN_WAV, writeFrom(plain = true, mix = true, wav = true))
        assertEquals(WriteFrom.PLAIN_RAW, writeFrom(plain = true, mix = false, wav = false))
        assertEquals(WriteFrom.MIX, writeFrom(plain = false, mix = true, wav = true))
        assertEquals(WriteFrom.WAV, writeFrom(plain = false, mix = false, wav = true))
        assertEquals(WriteFrom.RAW, writeFrom(plain = false, mix = false, wav = false))
    }

    @Test
    fun whatWasWrittenAheadFinishesOnlyItsOwnFileAndNeverThePlainWay() {
        assertTrue(mayFinishAhead(plain = false, ownFile = true))
        assertFalse(mayFinishAhead(plain = false, ownFile = false))
        assertFalse(mayFinishAhead(plain = true, ownFile = true))
    }

    @Test
    fun writingAheadNeverWritesWhatStopLeavesOut() {
        // AAC frames and WAV frames: whenever Stop comes later, it keeps at least what was written ahead.
        for ((perSecond, step) in listOf(48_000.0 / 1_024 to 1L, 48_000.0 to 997L)) {
            for (now in 0L..(perSecond * 3).toLong() step step) {
                for (later in now..now + (perSecond * 3).toLong() step step) {
                    assertTrue("$now then $later", aheadOfStop(now, perSecond) <= keptOnStop(later, perSecond))
                }
            }
        }
        // All but the cut is written ahead: of a minute of AAC frames, 9 wait for Stop.
        assertEquals(2_812L - 9, aheadOfStop(2_812, 48_000.0 / 1_024))
        assertEquals(0L, aheadOfStop(5, 48_000.0 / 1_024))
    }

    @Test
    fun aNewRecordingNeverPushesOutAnUnfinishedOne() {
        val disk = Disk()
        assertTrue(disk.journal.set("a", Step.PUBLISH))
        assertTrue(disk.journal.set("b", Step.RECORDING))
        assertEquals(mapOf("a" to Step.PUBLISH, "b" to Step.RECORDING), disk.journal.all())
        assertTrue(disk.journal.clear("b"))
        assertEquals(mapOf("a" to Step.PUBLISH), disk.journal.all())
    }

    @Test
    fun aJournalWriteThatDoesNotStickSaysSo() {
        val disk = Disk()
        disk.journal.set("a", Step.RECORDING)
        disk.failing = true
        assertFalse(disk.journal.set("b", Step.RECORDING))
        assertFalse(disk.journal.clear("a"))
        assertEquals(mapOf("a" to Step.RECORDING), disk.journal.all())
    }

    @Test
    fun theJournalSurvivesBeingWrittenDownAndSkipsDamage() {
        val entries = mapOf("content://media/1" to Step.DELETE, "content://media/2" to Step.PUBLISH)
        assertEquals(entries, decodeJournal(encodeJournal(entries)))
        assertEquals(mapOf("x" to Step.RECORDING), decodeJournal("RECORDING x\nNONSENSE y\nDELETE \n"))
        assertEquals(emptyMap<String, Step>(), decodeJournal(null))
    }

    /** A discard is noted before the recorder stops and again by the delete: the second costs no write. */
    @Test
    fun aStepNotedTwiceIsWrittenOnce() {
        var writes = 0
        val journal = Journal(load = { "DELETE x" }, save = {
            writes++
            true
        })
        assertTrue(journal.set("x", Step.DELETE))
        assertEquals(0, writes)
    }

    /** Process killed between Stop on a discard and the delete: the file must not come back. */
    @Test
    fun aDiscardedRecordingIsRemovedNotPublished() {
        val file = FakeFile(FileState.PLAYABLE)
        assertTrue(settle(Step.DELETE, file))
        assertEquals(listOf("delete", "drop raw"), file.did)
    }

    @Test
    fun aDeleteThatFailsKeepsItsEntry() {
        val file = FakeFile(FileState.PLAYABLE, deletable = false)
        assertFalse(settle(Step.DELETE, file))
        file.listed = null // cannot tell either
        assertFalse(settle(Step.DELETE, file))
        file.listed = false // turns out to be gone already
        assertTrue(settle(Step.DELETE, file))
    }

    @Test
    fun aFileOutOfReachIsLeftAlone() {
        for (step in listOf(Step.RECORDING, Step.PUBLISH)) {
            val file = FakeFile(FileState.UNKNOWN)
            assertFalse(settle(step, file))
            assertEquals(emptyList<String>(), file.did)
        }
    }

    @Test
    fun aMissingFileIsForgotten() {
        assertTrue(settle(Step.RECORDING, FakeFile(FileState.MISSING)))
    }

    @Test
    fun anInterruptedRecordingIsPublishedIfItPlaysAndRemovedIfNot() {
        val playable = FakeFile(FileState.PLAYABLE)
        assertTrue(settle(Step.RECORDING, playable))
        assertEquals(listOf("publish"), playable.did)
        val broken = FakeFile(FileState.BROKEN)
        assertTrue(settle(Step.RECORDING, broken))
        assertEquals(listOf("delete"), broken.did)
    }

    /** Killed mid-recording, stopped properly, or stopped badly: a raw take with sound always becomes the file. */
    @Test
    fun aRawTakeWithSoundBecomesTheRecordingHoweverItEnded() {
        for (step in listOf(Step.RECORDING, Step.PUBLISH)) {
            // The file itself is still empty, which would otherwise read as broken.
            val file = FakeFile(FileState.BROKEN, raw = RawState.SOUND)
            assertTrue(settle(step, file))
            assertEquals(listOf("build", "publish", "drop raw"), file.did)
        }
    }

    @Test
    fun theRawTakeStaysUntilTheFileIsPublished() {
        val unbuilt = FakeFile(FileState.BROKEN, raw = RawState.SOUND, buildable = false)
        assertFalse(settle(Step.RECORDING, unbuilt))
        assertEquals(listOf("build"), unbuilt.did)
        val unpublished = FakeFile(FileState.PLAYABLE, raw = RawState.SOUND, publishable = false)
        assertFalse(settle(Step.PUBLISH, unpublished))
        assertEquals(listOf("build", "publish"), unpublished.did)
        assertEquals(RawState.SOUND, unpublished.raw)
    }

    @Test
    fun anEmptyRawTakeIsRemovedWithItsFile() {
        val file = FakeFile(FileState.BROKEN, raw = RawState.EMPTY)
        assertTrue(settle(Step.PUBLISH, file))
        assertEquals(listOf("delete", "drop raw"), file.did)
        val stuck = FakeFile(FileState.BROKEN, raw = RawState.EMPTY, deletable = false)
        assertFalse(settle(Step.RECORDING, stuck))
        assertEquals(RawState.EMPTY, stuck.raw)
    }

    @Test
    fun aDiscardTakesTheRawTakeToo() {
        val file = FakeFile(FileState.BROKEN, raw = RawState.SOUND)
        assertTrue(settle(Step.DELETE, file))
        assertEquals(listOf("delete", "drop raw"), file.did)
    }

    @Test
    fun aRecordingStoppedProperlyIsNeverDeleted() {
        val file = FakeFile(FileState.BROKEN)
        assertTrue(settle(Step.PUBLISH, file))
        assertEquals(listOf("publish"), file.did)
        val refused = FakeFile(FileState.PLAYABLE, publishable = false)
        assertFalse(settle(Step.PUBLISH, refused))
    }

    /** Records what a trim did, and can fail at any step. */
    private class FakeTrim(
        val cutFails: Boolean = false,
        val noteSticks: Boolean = true,
        val copyFails: Boolean = false,
        val clearSticks: Boolean = true,
    ) : TrimOps {
        val did = mutableListOf<String>()

        override fun cut() {
            did += "cut"
            if (cutFails) throw IOException("cut")
        }

        override fun note() = noteSticks.also { did += "note" }

        override fun copyBack() {
            did += "copyBack"
            if (copyFails) throw IOException("killed")
        }

        override fun clearNote() = clearSticks.also { did += "clearNote" }

        override fun dropCut() {
            did += "dropCut"
        }
    }

    private fun run(trim: FakeTrim) = runCatching { trimInSteps(trim) }

    @Test
    fun aTrimRunsInTheSafeOrder() {
        val trim = FakeTrim()
        assertTrue(run(trim).getOrThrow())
        assertEquals(listOf("cut", "note", "copyBack", "clearNote", "dropCut"), trim.did)
    }

    @Test
    fun aTrimNoteThatDoesNotStickLeavesTheRecordingUntouched() {
        val trim = FakeTrim(noteSticks = false)
        assertTrue(run(trim).isFailure)
        assertEquals(listOf("cut", "note", "dropCut"), trim.did)
    }

    @Test
    fun aFailedCutLeavesTheRecordingUntouched() {
        val trim = FakeTrim(cutFails = true)
        assertTrue(run(trim).isFailure)
        assertEquals(listOf("cut", "dropCut"), trim.did)
    }

    @Test
    fun aTrimCutOffMidCopyKeepsTheNoteAndTheSpare() {
        val trim = FakeTrim(copyFails = true)
        assertTrue("said to be maybe half written", run(trim).exceptionOrNull() is HalfTrimmed)
        assertFalse("the spare stays", "dropCut" in trim.did)
        assertFalse("the note stays", "clearNote" in trim.did)
    }

    @Test
    fun onlyAFailedRewriteIsHalfTrimmed() {
        assertFalse(run(FakeTrim(cutFails = true)).exceptionOrNull() is HalfTrimmed)
        assertFalse(run(FakeTrim(noteSticks = false)).exceptionOrNull() is HalfTrimmed)
    }

    private val noteA = TrimNote("content://media/external/audio/media/1", "trimA.wav")
    private val noteB = TrimNote("content://media/external/audio/media/2", "trimB.m4a")

    /** [finishNotes] of [notes] for those [chosen], finishing all but [failing], crossing out all but [stuckKeys]. */
    private fun finished(
        notes: Map<String, TrimNote?>,
        chosen: Set<TrimNote>,
        failing: Set<TrimNote> = emptySet(),
        stuckKeys: Set<String> = emptySet(),
        tried: MutableList<TrimNote> = mutableListOf(),
    ) = finishNotes(notes, { it in chosen }, {
        tried += it
        it !in failing
    }) { it !in stuckKeys }

    @Test
    fun aTrimWaitingForTheUsersYesHoldsUpNoOther() {
        // A could not be finished and the user said no; B, trimmed now, finishes only its own.
        val tried = mutableListOf<TrimNote>()
        val notes = mapOf("trim/1" to noteA, "trim/2" to noteB)
        val left = finished(notes, chosen = setOf(noteB), failing = setOf(noteA), tried = tried)
        assertEquals(listOf(noteB), tried)
        assertEquals(mapOf("trim/1" to noteA), left)
    }

    @Test
    fun aNoteStaysUntilItsTrimIsFinishedAndCrossedOut() {
        val notes = mapOf("trim/1" to noteA, "trim/2" to noteB)
        val all = setOf(noteA, noteB)
        assertEquals(mapOf("trim/1" to noteA), finished(notes, all, failing = setOf(noteA)))
        assertEquals(mapOf("trim/2" to noteB), finished(notes, all, stuckKeys = setOf("trim/2")))
        assertEquals(emptyMap<String, TrimNote?>(), finished(notes, all))
    }

    @Test
    fun anUnreadableNoteIsCrossedOut() {
        // The one note from before each recording had its own, broken: it points to no spare.
        assertEquals(mapOf("trim/1" to noteA), finished(mapOf("trim" to null, "trim/1" to noteA), chosen = emptySet()))
    }

    @Test
    fun aSpareGoesOnlyOnceNoNotePointsToIt() {
        // A's trim waits for the user's yes: its spare may be the recording's only whole copy.
        val left = finished(mapOf("trim/1" to noteA, "trim/2" to noteB), chosen = setOf(noteB))
        val spares = listOf("trimA.wav", "trimB.m4a", "trim9.wav")
        assertEquals(listOf("trimB.m4a", "trim9.wav"), sparesToDrop(spares, left.values))
        assertEquals(emptyList<String>(), sparesToDrop(listOf("trimA.wav"), listOf(null, noteA)))
    }

    @Test
    fun aFinishedTrimWhoseNoteStaysKeepsItsSpare() {
        // Rewritten, but crossing the note out did not reach the disk: the next try finishes it again from the spare.
        val left = finished(mapOf("trim/1" to noteA), chosen = setOf(noteA), stuckKeys = setOf("trim/1"))
        assertEquals(emptyList<String>(), sparesToDrop(listOf("trimA.wav"), left.values))
    }

    @Test
    fun theSpareStaysUntilTheNoteIsCrossedOut() {
        val trim = FakeTrim(clearSticks = false)
        assertTrue(run(trim).getOrThrow())
        assertFalse("dropCut" in trim.did)
    }

    private class FakeInterrupted(val ready: Boolean, val error: Exception?, val exists: Boolean?) :
        InterruptedTrimOps {
        override fun cutReady() = ready

        override fun copyBack() {
            error?.let { throw it }
        }

        override fun targetExists() = exists
    }

    @Test
    fun anInterruptedTrimIsFinished() {
        assertTrue(finishTrim(FakeInterrupted(ready = true, error = null, exists = true)))
    }

    @Test
    fun anInterruptedTrimWaitsWhenTheRecordingOnlySeemsMissing() {
        val notFound = FileNotFoundException("provider restarting")
        assertFalse(finishTrim(FakeInterrupted(ready = true, error = notFound, exists = true)))
        assertFalse(finishTrim(FakeInterrupted(ready = true, error = notFound, exists = null)))
        assertTrue(finishTrim(FakeInterrupted(ready = true, error = notFound, exists = false)))
        assertFalse(finishTrim(FakeInterrupted(ready = true, error = IOException("full"), exists = true)))
    }

    @Test
    fun quickBookmarkTapsEndAsTheLastOne() {
        val writes = BookmarkWrites()
        assertTrue("first tap starts a writer", writes.want(1, true))
        val first = writes.next(1)
        assertEquals(true, first)
        // Tapped again while the first write is under way.
        assertFalse("no second writer", writes.want(1, false))
        writes.written(1, first!!)
        assertEquals("the writer goes round for the newest wish", false, writes.next(1))
        writes.written(1, false)
        assertNull(writes.next(1))
        assertNull(writes.wish(1))
        assertTrue("a later tap starts a new writer", writes.want(1, true))
    }

    @Test
    fun aDeletedRecordingLeavesAtOnceAndReturnsOnlyIfItsFileStayed() {
        val list = listOf(3L, 2L, 1L)
        val deletes = Deletes()
        assertEquals("nothing is being deleted", list, list.filterNot(deletes::hides))

        deletes.begin(setOf(2, 3))
        assertEquals("gone from the tap", listOf(1L), list.filterNot(deletes::hides))
        // A read of the list that began while the files were still going may list them: they stay hidden.
        deletes.settled(deletes.over())
        assertEquals(listOf(1L), list.filterNot(deletes::hides))

        deletes.end(setOf(2, 3))
        // 2 went, 3 could not be deleted: a read begun after the delete ended lists 3, and it is back.
        deletes.settled(deletes.over())
        assertEquals(listOf(3L, 1L), listOf(3L, 1L).filterNot(deletes::hides))
    }

    @Test
    fun aFileWithinASecondAndAFiftiethOfItsLengthAgrees() {
        // 100 s may differ by 1 s plus 2 s.
        assertTrue(lengthAgrees(writtenMs = 97_000, expectedMs = 100_000))
        assertTrue(lengthAgrees(writtenMs = 103_000, expectedMs = 100_000))
        assertFalse(lengthAgrees(writtenMs = 96_999, expectedMs = 100_000))
        assertFalse("a file that cannot be read plays 0 ms", lengthAgrees(writtenMs = 0, expectedMs = 5_000))
    }

    /** 5.39 and before took a file that plays 0 for a take of up to about a second, and let its raw take go. */
    @Test
    fun anUnreadableFileNeverAgreesHoweverShortTheTake() {
        assertFalse(lengthAgrees(writtenMs = 0, expectedMs = 800))
        assertTrue("a short one that plays agrees", lengthAgrees(writtenMs = 790, expectedMs = 800))
    }

    @Test
    fun aTrimKeepsFromItsStartToItsEndOrTheRecordingsEnd() {
        assertEquals(30_000L, keptMs(lengthMs = 600_000, startMs = 10_000, endMs = 40_000))
        assertEquals("to the end", 590_000L, keptMs(lengthMs = 600_000, startMs = 10_000, endMs = Long.MAX_VALUE))
    }

    @Test
    fun aCutThatStopsEarlyNeverReplacesTheRecording() {
        // The start-on-sound cut of a 10-minute take, read back only halfway.
        val kept = keptMs(lengthMs = 600_000, startMs = 4_000, endMs = Int.MAX_VALUE.toLong())
        assertFalse(lengthAgrees(writtenMs = 300_000, expectedMs = kept))
        assertTrue(lengthAgrees(writtenMs = 595_977, expectedMs = kept))
    }
}
