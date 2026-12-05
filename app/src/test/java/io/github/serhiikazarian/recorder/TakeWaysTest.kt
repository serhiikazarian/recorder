package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order in which a take's recorder is set up ([takeWays]): music mode does what the phone allows. */
class TakeWaysTest {
    private val unprocessed = 9
    private val speechRecognition = 6
    private val usual = 1

    @Test
    fun aPlainTakeTriesStereoThenMonoIntoARawTakeFirst() {
        val ways = takeWays(listOf(usual), music = false)
        assertEquals(
            listOf(
                TakeWay(true, usual, 2, BIT_RATE_PER_CHANNEL),
                TakeWay(true, usual, 1, BIT_RATE_PER_CHANNEL),
                TakeWay(false, usual, 2, BIT_RATE_PER_CHANNEL),
                TakeWay(false, usual, 1, BIT_RATE_PER_CHANNEL),
            ),
            ways,
        )
    }

    @Test
    fun musicModeStartsWithEverythingItAsksFor() {
        val first = takeWays(listOf(unprocessed, speechRecognition, usual), music = true).first()
        assertEquals(TakeWay(true, unprocessed, 2, MUSIC_BIT_RATE_PER_CHANNEL), first)
    }

    /** Before 2.35 a refused music source dropped music mode's bitrate too, and a refused raw take all of it. */
    @Test
    fun aRefusedPartOfMusicModeTakesNothingElseWithIt() {
        val ways = takeWays(listOf(unprocessed, speechRecognition, usual), music = true)
        assertTrue(TakeWay(true, usual, 2, MUSIC_BIT_RATE_PER_CHANNEL) in ways)
        assertTrue(TakeWay(false, unprocessed, 2, MUSIC_BIT_RATE_PER_CHANNEL) in ways)
        val firstMono = ways.indexOfFirst { it.channels == 1 }
        assertTrue("music mode's sound comes before stereo", firstMono < ways.indexOfFirst { it.source == usual })
        assertEquals("every combination, once", 2 * 3 * 2 * 2, ways.toSet().size)
    }

    @Test
    fun theRawTakeComesBeforeAnyPartOfMusicMode() {
        val ways = takeWays(listOf(unprocessed, speechRecognition, usual), music = true)
        assertEquals(ways.size / 2, ways.takeWhile { it.rawTake }.size)
        assertEquals(TakeWay(false, usual, 1, BIT_RATE_PER_CHANNEL), ways.last())
    }
}
