package io.github.serhiikazarian.recorder

/** The dip under a speed change ([PlayRules.dipVolume]): out, so the old sound never stops on a click. */
private const val DIP_OUT_MS = 60L

/** Quiet while the phone rebuilds its sound path at the new speed: the gap goes unheard. */
private const val DIP_QUIET_MS = 150L

/** Back in, gently. */
private const val DIP_IN_MS = 150L

/** Between the dip's volume steps. */
internal const val DIP_STEP_MS = 15L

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
     * The time the seek row reads at [positionMs] of a file the player finds [playerMs] long, for a recording whose
     * card says [lengthMs] ([shownLength]): never past the card's length, and that length itself at the file's end,
     * so the times under the bar never disagree with the card's.
     */
    fun shownPosition(positionMs: Long, playerMs: Long, lengthMs: Long): Long =
        if (playerMs > 0 && positionMs >= playerMs) lengthMs else minOf(positionMs, lengthMs)

    /**
     * The speed as the player, holding [held] (null: nothing) at [speed], turns to [next] (null: lets go). A speed
     * is chosen for one play of one recording and never outlives it. 2.15 put it back only after a play to its own
     * end, so one chosen once and then paused, closed, looped or left in Trim played every recording after it
     * (Serj on 2.45: "I turn on track and it unexpectedly goes 1.5"). Only a speed chosen with nothing held, in
     * Trim before its first preview, is [next]'s.
     */
    fun speedOnTurn(speed: Float, held: Long?, next: Long?): Float = if (held == null && next != null) speed else 1f

    /**
     * Whether a change of speed [from] one [to] another rebuilds the phone's sound path: a long recording plays on
     * a low-power path that only knows 1×, and leaving 1× moves it, a short gap with a click (Serj on 3.04: "when I
     * change speed from 1.0 to 1.3 there's short clipping"). Playback dips under it ([dipVolume]).
     */
    fun rebuildsOnSpeed(from: Float, to: Float): Boolean = from == 1f && to != 1f

    /**
     * The volume at [step] of the dip, [DIP_STEP_MS] apart: out, quiet, back in, on a curve the ear hears as even;
     * null once it is over. The new speed is set in the quiet ([speedsAt]).
     */
    fun dipVolume(step: Int): Float? {
        val ms = step * DIP_STEP_MS
        val back = ms - DIP_OUT_MS - DIP_QUIET_MS
        val level = when {
            ms < DIP_OUT_MS -> 1f - ms.toFloat() / DIP_OUT_MS
            back < 0 -> 0f
            back < DIP_IN_MS -> back.toFloat() / DIP_IN_MS
            else -> return null
        }
        return level * level
    }

    /** Whether the dip sets the new speed at [step]: one step after it falls quiet, so the quiet has landed. */
    fun speedsAt(step: Int): Boolean = step == (DIP_OUT_MS / DIP_STEP_MS).toInt() + 1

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
