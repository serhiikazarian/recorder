package io.github.serhiikazarian.recorder

/**
 * What [Player] does at the edges of a play: the loop, the trim preview's end handle, the end of the recording.
 * Pure, so the tests can hold it to what earlier versions got wrong (2.27, 2.31).
 */
internal object PlayRules {
    /**
     * Whether the phone's player repeats the whole recording by itself: only when looped and not in a trim
     * preview, where a loop could jump back to the start before the stop at the end handle is checked, and play
     * on. There [atWindowEnd] turns it instead.
     */
    fun repeats(looped: Boolean, previewing: Boolean): Boolean = looped && !previewing

    /**
     * Whether a play read at [positionMs] has reached its end and is let go of, without waiting for the phone's
     * own word, which can come a second late at speeds other than 1× (Serj: "stutters for a second"). Not while
     * it repeats or a trim preview keeps it, and not while the length is unknown (0).
     */
    fun playedToEnd(positionMs: Long, durationMs: Long, repeats: Boolean, previewing: Boolean): Boolean =
        durationMs > 0 && positionMs >= durationMs && !repeats && !previewing

    /**
     * The speed as the player, holding [held] (null: nothing) at [speed], turns to [next] (null: lets go). A speed
     * is chosen for one play of one recording and never outlives it. 2.15 put it back only after a play to its own
     * end, so one chosen once and then paused, closed, looped or left in Trim played every recording after it
     * (Serj on 2.45: "I turn on track and it unexpectedly goes 1.5"). Only a speed chosen with nothing held, in
     * Trim before its first preview, is [next]'s.
     */
    fun speedOnTurn(speed: Float, held: Long?, next: Long?): Float = if (held == null && next != null) speed else 1f

    /** Where a seek to [ms] lands: within the recording once it is open; before that only its length is unsure. */
    fun seekTarget(ms: Long, prepared: Boolean, durationMs: Long): Long =
        if (prepared) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)

    /**
     * The trim preview's check at [positionMs], playing at [speed], kept to the end handle [endMs]: past it, a
     * looped recording turns back to the start handle [fromMs]. Then it pauses if nothing is left, or else checks
     * again just when playback will be at the end. After a turn it waits the whole window rather than read the
     * position, which the phone may not have moved yet.
     */
    fun atWindowEnd(positionMs: Long, endMs: Long, fromMs: Long, looped: Boolean, speed: Float): WindowCheck {
        var left = endMs - positionMs
        var turnTo: Long? = null
        if (left <= 0 && looped) {
            turnTo = fromMs
            left = endMs - fromMs
        }
        val wait = if (left <= 0) null else (left / speed).toLong().coerceAtLeast(1)
        return WindowCheck(turnTo, wait)
    }
}

/** What [PlayRules.atWindowEnd] says: go back to [turnToMs] first, if any; then check again after [waitMs] or pause. */
internal data class WindowCheck(val turnToMs: Long?, val waitMs: Long?)
