package io.github.serhiikazarian.recorder

/*
 * How long a recording's empty ends are, for Trim (Serj: "obvious intro and outro garbage"): silence or noise before
 * the first voice or music, and after the last. Pure, so tests run it.
 */

/** How far in from each end the empty stretch is looked for, in ms: one longer than this is not obvious. */
internal const val EDGE_SCAN_MS = 60_000L

/** An end counts as empty only when longer than this, in ms (Serj: "reduce seconds cap if necessary"). */
private const val SHORTEST_EDGE_MS = 1_500L

/** An end's sound is weighed in blocks this long, in ms... */
internal const val EDGE_BLOCK_MS = 50

/** ...and heard by YAMNet in slices starting this far apart, in ms. */
internal const val EDGE_HOP_MS = 500

/**
 * How long the empty stretch at one end of a recording is, in ms, read inward from that end: [levels] is each
 * [EDGE_BLOCK_MS] block's level in dB, the outermost first, and [sounding] whether YAMNet hears a voice or music in
 * the slice that begins [EDGE_HOP_MS] times its index in (null without YAMNet: any sound will do). The first block
 * [GATE_DB] over the quietest, heard as sounding in its slice and the next one too, is where the sound begins: a voice
 * or music goes on, where the record tap's knock, heard as a drum for a moment, does not. Empty up to there for more
 * than [SHORTEST_EDGE_MS], the empty end stops [PRE_ROLL_MS] short of it, so no first syllable or last ring is cut;
 * otherwise, or when nothing sounds, 0.
 */
internal fun emptyEdgeMs(levels: DoubleArray, sounding: ((Int) -> Boolean)?): Long {
    val room = maxOf(levels.minOrNull() ?: return 0, QUIETEST_ROOM_DB)
    val blocksPerHop = EDGE_HOP_MS / EDGE_BLOCK_MS
    val heard = HashMap<Int, Boolean>()

    // Heard in the slice that starts at or just before the block, and still in the next one, half a second on.
    fun sounds(block: Int) = sounding == null ||
        (block / blocksPerHop..block / blocksPerHop + 1).all { heard.getOrPut(it) { sounding(it) } }

    val first = levels.indices.firstOrNull { levels[it] >= room + GATE_DB && sounds(it) } ?: return 0
    val empty = first * EDGE_BLOCK_MS
    return if (empty > SHORTEST_EDGE_MS) empty - PRE_ROLL_MS else 0
}
