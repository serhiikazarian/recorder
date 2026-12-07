package io.github.serhiikazarian.recorder

/**
 * The call rules of a take: a call under way pauses it; once that call ends it waits a few seconds and resumes by
 * itself, unless Pause is pressed meanwhile; a take the user paused stays paused through a call. Pure, so the
 * sequences are tested; [RecordingService] carries out each [Step] and keeps the wait's timer.
 */
internal class CallPause {
    /** What the service does about a change ([modeChanged]). */
    enum class Step {
        NONE,

        /** Pause the take: a call began. */
        PAUSE,

        /** Start the wait, after which the take resumes: the call that paused it ended. */
        WAIT,

        /** Call off the wait and keep the take paused: another call began meanwhile. */
        STOP_WAITING,
    }

    /** The take was paused by a call and not resumed since: the call's end resumes it. */
    var byCall = false
        private set

    /** The take waits to resume by itself after a call ([Step.WAIT]). */
    var waiting = false
        private set

    /** The phone's sound mode changed to a call under way, or not ([inCall]), while the take is [paused] or not. */
    fun modeChanged(inCall: Boolean, paused: Boolean): Step = when {
        inCall && waiting -> {
            // A new call during the wait after the last one: it waits for this one's end.
            waiting = false
            byCall = true
            Step.STOP_WAITING
        }
        // Paused already, by the user or by this same call: nothing changes.
        inCall && paused -> Step.NONE
        inCall -> {
            byCall = true
            Step.PAUSE
        }
        byCall -> {
            byCall = false
            if (paused) {
                waiting = true
                Step.WAIT
            } else {
                Step.NONE
            }
        }
        else -> Step.NONE
    }

    /** Pause was pressed; true when that was during the wait, which it calls off: the take stays paused. */
    fun pausePressed(): Boolean {
        val wasWaiting = waiting
        waiting = false
        return wasWaiting
    }

    /** The take resumed, by itself after the wait or by Resume: no call holds it any more. */
    fun resumed() {
        byCall = false
        waiting = false
    }
}
