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

    private fun waitEnds() {
        calls.resumed()
        paused = false
    }

    @Test
    fun aCallPausesTheTakeAndItsEndWaitsThenResumes() {
        assertEquals(Step.PAUSE, mode(inCall = true))
        // Ringing to answered, or phone to internet call: still the same call.
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.WAIT, mode(inCall = false))
        assertTrue(calls.waiting)
        waitEnds()
        assertFalse(calls.byCall)
        assertEquals(Step.NONE, mode(inCall = false))
    }

    @Test
    fun aCallDuringTheWaitWaitsForItsOwnEnd() {
        mode(inCall = true)
        mode(inCall = false)
        assertEquals(Step.STOP_WAITING, mode(inCall = true))
        assertFalse(calls.waiting)
        assertTrue(paused)
        assertEquals(Step.WAIT, mode(inCall = false))
    }

    @Test
    fun pauseDuringTheWaitKeepsTheTakePaused() {
        mode(inCall = true)
        mode(inCall = false)
        assertTrue(calls.pausePressed())
        assertFalse(calls.waiting)
        // Nothing resumes it now: neither a later call's end nor a quiet mode change.
        assertEquals(Step.NONE, mode(inCall = false))
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.NONE, mode(inCall = false))
        assertTrue(paused)
    }

    @Test
    fun aTakeThePersonPausedStaysPausedThroughACall() {
        paused = true
        assertFalse(calls.pausePressed())
        assertEquals(Step.NONE, mode(inCall = true))
        assertEquals(Step.NONE, mode(inCall = false))
        assertFalse(calls.waiting)
    }

    @Test
    fun resumeDuringTheCallEndsTheCallsHold() {
        mode(inCall = true)
        // The person resumed by hand while the call went on.
        calls.resumed()
        paused = false
        assertEquals(Step.NONE, mode(inCall = false))
        assertFalse(calls.waiting)
    }
}
