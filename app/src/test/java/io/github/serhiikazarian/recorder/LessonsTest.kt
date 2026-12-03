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
        val start = text.indexOf("fun $name(")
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
        val copyBack = body(source("Recordings.kt"), "copyBack")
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
}
