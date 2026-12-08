package io.github.serhiikazarian.recorder

/**
 * The call rules of a take: a call under way pauses it; once that call ends the take stays paused and the user is told,
 * never resumed behind their back; a take the user paused stays paused through a call, untold. Pure, so the sequences
 * are tested; [RecordingService] carries out each [Step].
 */
internal class CallPause {
    /** What the service does about a change ([modeChanged]). */
    enum class Step {
        NONE,

        /** Pause the take: a call began. */
        PAUSE,

        /** Tell the user the call that paused the take has ended: it waits, paused, for Resume or Stop. */
        ENDED,
    }

    /** The take was paused by a call and not resumed since. */
    var byCall = false
        private set

    /** The phone's sound mode changed to a call under way, or not ([inCall]), while the take is [paused] or not. */
    fun modeChanged(inCall: Boolean, paused: Boolean): Step = when {
        // Paused already, by the user or by this same call: nothing changes.
        inCall && paused -> Step.NONE
        inCall -> {
            byCall = true
            Step.PAUSE
        }
        byCall -> {
            byCall = false
            if (paused) Step.ENDED else Step.NONE
        }
        else -> Step.NONE
    }

    /** The take resumed by Resume: no call holds it any more. */
    fun resumed() {
        byCall = false
    }
}
