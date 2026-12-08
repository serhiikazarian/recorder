package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.CallPause.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A take through calls, as the service drives it: each [Step] carried out as the service does. */
class CallPauseTest {
    private val calls = CallPause()

    /** Whether the take is paused, as the service would have it. */
    private var paused = false

    private fun mode(inCall: Boolean): Step = calls.modeChanged(inCall, paused).also {
        if (it == Step.PAUSE) paused = true
    }

    @Test
    fun aCallPausesTheTakeAndItsEndLeavesItPaused() {
        assertEquals(Step.PAUSE, mode(inCall = true))
        // Ringing to answered, or phone to internet call: still the same call.
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.ENDED, mode(inCall = false))
        assertFalse(calls.byCall)
        // Nothing resumes it afterwards: neither a quiet mode change nor another call's end.
        assertEquals(Step.NONE, mode(inCall = false))
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.NONE, mode(inCall = false))
        assertTrue(paused)
    }

    @Test
    fun aTakeThePersonPausedStaysPausedThroughACallUntold() {
        paused = true
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.NONE, mode(inCall = false))
        assertFalse(calls.byCall)
    }

    @Test
    fun resumeDuringTheCallEndsTheCallsHold() {
        mode(inCall = true)
        // The person resumed by hand while the call went on.
        calls.resumed()
        paused = false
        assertEquals(Step.NONE, mode(inCall = false))
        // A new call pauses it again.
        assertEquals(Step.PAUSE, mode(inCall = true))
    }
}
