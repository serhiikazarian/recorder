package io.github.serhiikazarian.recorder

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strings, characters and comments. */
private val NOT_CODE = Regex(""""{3}[\s\S]*?"{3}|"(\\.|[^"\\\n])*"|'(\\.|[^'\\\n])'|/\*[\s\S]*?\*/|//[^\n]*""")

/** An argument given by name: `wav = true`, not `wav == true`. */
private val NAMED = Regex("""^\s*\w+\s*=(?!=)""")

/**
 * CLAUDE.md, "Flags by name": yes/no values side by side, swapped, still compile. Every call that makes one of
 * [TYPES], anywhere in the app, gives its first yes/no value and all after it by name. Reads the source, as
 * [LessonsTest] does.
 */
class FlagsByNameTest {
    private val sources = File("src/main/java/io/github/serhiikazarian/recorder").walk()
        .filter { it.extension == "kt" }
        .associate { it.path to code(it.readText()) }

    @Test
    fun yesNoValuesSideBySideArePassedByName() {
        for (type in TYPES) {
            val declared = sources.values.firstNotNullOfOrNull { text ->
                Regex("""\bclass $type\(""").find(text)?.let { arguments(text, it.range.last) }
            }
            val first = declared?.indexOfFirst { it.contains(Regex(""":\s*Boolean\b""")) } ?: -1
            assertTrue("$type or its yes/no values are gone; update this test", first >= 0)
            for ((path, text) in sources) {
                for (call in Regex("""(?<![\w.])$type\(""").findAll(text)) {
                    if (text.substring(0, call.range.first).trimEnd().endsWith("class")) continue
                    val unnamed = arguments(text, call.range.last).takeWhile { !NAMED.containsMatchIn(it) }
                    val line = text.take(call.range.first).count { it == '\n' } + 1
                    assertTrue("$path:$line: give $type's yes/no values by name, as wav = wav", unnamed.size <= first)
                }
            }
        }
    }

    /** The arguments of the call or the parameters of the declaration whose `(` is at [open], each as written. */
    private fun arguments(text: String, open: Int): List<String> {
        val found = mutableListOf<String>()
        var depth = 0
        var from = open + 1
        for (i in open until text.length) {
            when (text[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (--depth == 0) return (found + text.substring(from, i)).filter { it.isNotBlank() }
                ',' -> if (depth == 1) found += text.substring(from, i).also { from = i + 1 }
            }
        }
        return found
    }

    /** [text] without its strings and comments, so a bracket or a name in them misleads nothing; lines kept. */
    private fun code(text: String): String = NOT_CODE.replace(text) { it.value.filter { c -> c == '\n' } }

    private companion object {
        /** The ones CLAUDE.md names: [Recording]'s bookmarked, wav and overdub; [MixNote]'s loop and wav. */
        val TYPES = listOf("Recording", "MixNote")
    }
}
