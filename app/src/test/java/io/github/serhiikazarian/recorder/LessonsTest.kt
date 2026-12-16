package io.github.serhiikazarian.recorder

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mistakes that reached a release once, kept from coming back. They lived in Android's media code,
 * which tests off the phone cannot run, so these read the source itself for the step that went wrong.
 */
class LessonsTest {
    private val sources = File("src/main/java/io/github/serhiikazarian/recorder")

    private fun source(name: String) = File(sources, name).readText()

    /** Where the function [name] sits in [text], up to the brace that closes it. */
    private fun span(text: String, name: String): IntRange {
        // Not a step of a trim, which has the same name as the function that does it.
        val start = Regex("""(?<!override )fun $name\(""").find(text)?.range?.first ?: -1
        assertTrue("fun $name is gone; update this test", start >= 0)
        return start until text.indexOf("\n    }\n", start)
    }

    private fun body(text: String, name: String) = text.substring(span(text, name))

    /**
     * 1.36 to 1.39 marked a trimmed recording unfinished again so MediaStore would re-read it; when
     * finishing it failed, the recording vanished from every app. Only a brand-new file may be unfinished.
     */
    @Test
    fun onlyANewFileIsEverMarkedUnfinished() {
        val marks = sources.walk().filter { it.extension == "kt" }.flatMap { file ->
            Regex("""IS_PENDING,\s*1\b""").findAll(file.readText()).map { file.name to it.range.first }
        }.toList()
        assertEquals("IS_PENDING is set to 1 in one place only", 1, marks.size)
        val (file, at) = marks.single()
        assertEquals("Recordings.kt", file)
        assertTrue("only insertPending sets it", at in span(source(file), "insertPending"))
    }

    /** 1.31 and before emptied the recording before the cut was open: a missing cut lost the recording. */
    @Test
    fun trimOpensTheCutBeforeEmptyingTheRecording() {
        val copyBack = body(source("Trims.kt"), "copyBack")
        val opensCut = copyBack.indexOf("cut.inputStream()")
        val empties = copyBack.indexOf("\"wt\"")
        assertTrue("copyBack reads the cut", opensCut >= 0)
        assertTrue("copyBack overwrites the recording", empties >= 0)
        assertTrue("the cut is opened first", opensCut < empties)
    }

    /** 1.37 seeked through the recording to read its waveform, landed behind itself and never finished. */
    @Test
    fun theWaveformReaderNeverSeeks() {
        val peaks = source("Peaks.kt").lines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        assertFalse(Regex("""\bseekTo\(""").containsMatchIn(peaks))
        assertTrue("it steps instead", peaks.contains(".advance()"))
    }

    /** 1.81 kept a new recorder only once prepare() worked, so one that failed was never released. */
    @Test
    fun aRecorderIsKeptBeforeItIsPrepared() {
        val open = body(source("RecordingService.kt"), "openRecorder")
        val kept = open.indexOf("recorder = ")
        val prepared = open.indexOf("prepare()")
        assertTrue("openRecorder keeps and prepares the recorder", kept >= 0 && prepared >= 0)
        assertTrue("kept first", kept < prepared)
    }

    /** 1.81 noted a discard only in memory: a process killed before the delete brought the file back. */
    @Test
    fun aDiscardIsNotedBeforeTheRecorderStops() {
        val finish = body(source("RecordingService.kt"), "finish")
        val noted = finish.indexOf("noteDiscard(")
        val stopped = finish.indexOf("recorder?.stop()")
        assertTrue("finish notes the discard and stops the recorder", noted >= 0 && stopped >= 0)
        assertTrue("noted first", noted < stopped)
    }

    /** 1.81 overwrote the recording even when the trim note had not reached the disk. */
    @Test
    fun trimGoesThroughTheSafeSteps() {
        val trim = body(source("Trims.kt"), "trim")
        assertTrue(trim.contains("trimInSteps("))
        assertFalse("no bare copy outside the steps", Regex("""\bcopyBack\(context""").findAll(trim).count() > 1)
    }

    /**
     * 5.35 and before let a recording whose rewrite failed open again: half written, and a second trim of it finished
     * the first, then cut on top of it. Now it is finished at once, or held shut and put to the user.
     */
    @Test
    fun aFailedRewriteKeepsTheRecordingShut() {
        val trim = body(source("Trims.kt"), "trim")
        assertTrue(trim.contains("catch (e: HalfTrimmed)"))
        assertTrue(trim.contains("putToUser("))
    }

    /**
     * 5.02 and before let a start-on-sound take's card land before its empty start was cut: its length read short,
     * full, short, and a Trim or Delete could slip in between. What is still owed to a take is done before it lands.
     */
    @Test
    fun aTakeLandsOnlyOnceAllIsDone() {
        val finishing = body(source("Takes.kt"), "finishRecording")
        val owed = finishing.indexOf("onDone(")
        val cut = finishing.indexOf("cutHead(")
        val lands = finishing.indexOf("doneSaving(")
        assertTrue("finishRecording hands over, cuts the wait and lands the take", owed >= 0 && cut >= 0 && lands >= 0)
        assertTrue("handed over and cut first", owed < lands && cut < lands)
    }

    /** 5.25 and before stopped writing ahead only once it finished the file: a quick Record and Stop left it on. */
    @Test
    fun everySaveStopsWritingAhead() {
        val finishing = body(source("Takes.kt"), "finishRecording")
        val stopped = finishing.indexOf("SaveAhead.drop(uri)")
        val settled = finishing.lastIndexOf("settle(")
        assertTrue("finishRecording stops writing ahead after its last try", stopped > settled && settled >= 0)
    }

    /**
     * A start-on-sound take's wait is cut once: its note goes before the cut, so a later start never cuts it again;
     * and its journal entry too, so a later start never takes the file the cut half copied back for a broken one.
     */
    @Test
    fun aWaitIsForgottenBeforeItIsCut() {
        val cut = body(source("Takes.kt"), "cutHead")
        val forgotten = cut.indexOf("remove(KEY_HEAD")
        val trimmed = cut.indexOf("trimInBackground(")
        assertTrue("cutHead forgets the wait and cuts it", forgotten >= 0 && trimmed >= 0)
        assertTrue("forgotten first", forgotten < trimmed)
        for (name in listOf("finishRecording", "settleUnfinished")) {
            val owner = body(source("Takes.kt"), name)
            val cleared = owner.indexOf("clear(uri.toString())")
            assertTrue(
                "$name crosses the take out before its wait is cut",
                cleared in 0 until owner.indexOf("cutHead("),
            )
        }
    }

    /** 5.03 and before let an .m4a cut that stopped reading early take the recording's place: its end was gone. */
    @Test
    fun aTrimMeasuresItsCutBeforeItIsNoted() {
        val trim = body(source("Trims.kt"), "trim")
        val measured = trim.indexOf("lengthAgrees(")
        val noted = trim.indexOf("fun note()")
        assertTrue("the cut is measured", measured >= 0 && noted >= 0)
        assertTrue("measured in the cut, before the note", measured < noted)
    }

    /** 5.03 and before mixed an overdub's voice alone when its song could not be read for a moment, then let it go. */
    @Test
    fun anOverdubLosesItsSongOnlyWhenTheSongIsGone() {
        val mixer = body(source("Mixdown.kt"), "mixer")
        assertTrue("asks whether the song is still there", mixer.contains("Recordings.exists("))
        assertTrue("and otherwise fails the save", mixer.contains("throw e"))
    }

    /** The phone test finds its buttons by their English words: a reworded one would fail it, unseen until then. */
    @Test
    fun thePhoneTestsWordsAreStillOnScreen() {
        val strings = File("src/main/res/values/strings.xml").readText()
        val words = Regex("""(?:tap|find_control) "([^"$]+)"""").findAll(File("../tools/smoke.sh").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue("smoke.sh taps something", words.isNotEmpty())
        // Matched as patterns, as smoke.sh does ("." for the "?" of a question).
        words.forEach { assertTrue("\"$it\" is in strings.xml", Regex(">$it<").containsMatchIn(strings)) }
    }

    /** 5.03 and before showed Android's delete prompt, which deletes by itself, before skipping one being trimmed. */
    @Test
    fun aBusyRecordingIsLeftOutBeforeAndroidIsAskedToDeleteIt() {
        val change = body(source("MainViewModel.kt"), "change")
        val leftOut = change.indexOf("notBusy(")
        val asked = change.indexOf("deleteRequest(")
        assertTrue("change leaves busy ones out and asks Android", leftOut >= 0 && asked >= 0)
        assertTrue("left out first", leftOut < asked)
    }
}
