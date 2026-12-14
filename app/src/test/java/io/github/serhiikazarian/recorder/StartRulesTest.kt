package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a take started on sound begins ([StartRules]): a loud stretch over the room is judged, from its start. */
class StartRulesTest {
    private val hopMs = 250L

    /** Feeds [levels], one a hop from 0 ms; the answer of the last. */
    private fun StartRules.feed(vararg levels: Double): Boolean =
        levels.mapIndexed { i, db -> hop(db, i * hopMs) }.last()

    @Test
    fun aQuietRoomIsNeverJudged() {
        val rules = StartRules()
        assertFalse(rules.feed(-70.0, -68.0, -71.0, -66.0))
        assertNull(rules.startAt)
    }

    @Test
    fun aVoiceOverTheRoomIsJudgedAndStartsHalfASecondBeforeIt() {
        val rules = StartRules()
        assertTrue(rules.feed(-65.0, -65.0, -65.0, -65.0, -30.0, -32.0))
        assertEquals(4 * hopMs - PRE_ROLL_MS, rules.startAt)
    }

    @Test
    fun aVoiceAlreadyThereAsItStartsIsJudgedFromTheStart() {
        val rules = StartRules()
        assertTrue(rules.feed(-30.0))
        assertEquals(-PRE_ROLL_MS, rules.startAt)
    }

    /** A cough YAMNet turned down, then a second of quiet: the voice after it starts afresh, from itself. */
    @Test
    fun aSoundNotHeardAsAVoiceIsForgottenAfterASecondOfQuiet() {
        val rules = StartRules()
        rules.feed(-65.0, -25.0, -65.0, -65.0, -65.0, -65.0)
        assertNull(rules.startAt)
        assertTrue(rules.hop(-30.0, 10_000))
        assertEquals(10_000 - PRE_ROLL_MS, rules.startAt)
    }

    /** A breath between words keeps the start where the words began. */
    @Test
    fun aShortGapKeepsTheStart() {
        val rules = StartRules()
        assertTrue(rules.feed(-65.0, -30.0, -65.0, -30.0))
        assertEquals(hopMs - PRE_ROLL_MS, rules.startAt)
    }

    /** A fan switched on: judged at first, then taken as the room once its level is followed. */
    @Test
    fun aLouderRoomBecomesTheRoom() {
        val rules = StartRules()
        assertTrue(rules.feed(-65.0, -45.0))
        val judged = (0 until 60).map { rules.hop(-45.0, 1_000 + it * hopMs) }
        assertFalse(judged.last())
        assertFalse("a voice just over the fan is not loud enough", rules.hop(-40.0, 20_000))
        assertTrue(rules.hop(-30.0, 20_250))
    }

    @Test
    fun silenceIsFarBelowAnyBar() {
        assertTrue(levelDb(FloatArray(100), 100) < -150)
        assertEquals(0.0, levelDb(FloatArray(100) { 1f }, 100), 1e-6)
        assertEquals(-6.02, levelDb(FloatArray(100) { if (it % 2 == 0) 0.5f else -0.5f }, 100), 0.01)
    }
}
