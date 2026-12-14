package io.github.serhiikazarian.recorder

/*
 * How long a recording's empty ends are, for Trim (Serj: "obvious intro and outro garbage"): silence or noise before
 * the first voice or music, and after the last. Pure, so tests run it.
 */

/** How far in from each end the empty stretch is looked for, in ms: one longer than this is not obvious. */
internal const val EDGE_SCAN_MS = 60_000L

/** An end counts as empty only when longer than this, in ms (Serj: "reduce seconds cap if necessary"). */
private const val SHORTEST_EDGE_MS = 1_500L

/**
 * A block this far under the loudest within [NEAR_LOUDEST_MS] further in, in dB, is silence however YAMNet hears it: a
 * last chord's dying ring (Serj: "silence should get same treatment"). Only so near: weighed against the whole end, a
 * soft opening under a loud chorus was silence too (Serj, 4.99: "start suggestion proposed to cut too much").
 */
private const val UNDER_LOUDEST_DB = 30.0

/** How far further in, in ms, a block's loudest neighbour is looked for: a ring dies within this of its chord. */
private const val NEAR_LOUDEST_MS = 3_000

/**
 * Quiet this long, in ms, parts one sound from the next: the sound YAMNet confirms began with the loud blocks right
 * before it, a voice's or a song's soft first moments, but not with a knock a second earlier.
 */
private const val SOUND_GAP_MS = 300

/**
 * The room is as loud as the quietest this long of an end, in ms: a moment's hush, as a recording's very first or last
 * moment can be, is not the room, and the room's hiss weighed against it was sound (Serj, 5.05). Only this short: a
 * song's soft intro, with no pause in the end, would be the room itself.
 */
private const val ROOM_MS = 150

/** An end's sound is weighed in blocks this long, in ms... */
internal const val EDGE_BLOCK_MS = 50

/** ...and heard by YAMNet in slices starting this far apart, in ms. */
internal const val EDGE_HOP_MS = 500

/**
 * How long the empty stretch at one end of a recording is, in ms, read inward from that end: [levels] is each
 * [EDGE_BLOCK_MS] block's level in dB, the outermost first, and [sounding] whether YAMNet hears a voice or music in
 * the slice that begins [EDGE_HOP_MS] times its index in (null without YAMNet: any sound will do). The first block
 * [GATE_DB] over the room ([ROOM_MS]) and less than [UNDER_LOUDEST_DB] under the loudest near it, heard as sounding in
 * its slice and the next one too, is heard as sound: a voice or music goes on, where the record tap's knock, heard as a
 * drum for a moment, does not. The sound began where the loud blocks right before it began, gaps under [SOUND_GAP_MS]
 * bridged (Serj, 4.99: "start suggestion proposed to cut too much"). Empty up to there for more than
 * [SHORTEST_EDGE_MS], the empty end stops [PRE_ROLL_MS] short of it, so no first syllable is cut; otherwise, or when
 * nothing sounds, 0.
 */
internal fun emptyEdgeMs(levels: DoubleArray, sounding: ((Int) -> Boolean)?): Long {
    if (levels.isEmpty()) return 0
    val room = maxOf(levels.sorted()[minOf(ROOM_MS / EDGE_BLOCK_MS, levels.size) - 1], QUIETEST_ROOM_DB)
    val blocksPerHop = EDGE_HOP_MS / EDGE_BLOCK_MS
    val near = NEAR_LOUDEST_MS / EDGE_BLOCK_MS
    val heard = HashMap<Int, Boolean>()

    // Heard in the slice that starts at or just before the block, and still in the next one, half a second on.
    fun sounds(block: Int) = sounding == null ||
        (block / blocksPerHop..block / blocksPerHop + 1).all { heard.getOrPut(it) { sounding(it) } }

    fun loud(block: Int) = levels[block] >= room + GATE_DB &&
        levels[block] >= (block until minOf(levels.size, block + near)).maxOf { levels[it] } - UNDER_LOUDEST_DB

    val heardAt = levels.indices.firstOrNull { loud(it) && sounds(it) } ?: return 0
    val gap = SOUND_GAP_MS / EDGE_BLOCK_MS
    var first = heardAt
    var block = heardAt - 1
    while (block >= 0 && block >= first - gap) {
        if (loud(block)) first = block
        block--
    }
    val empty = first * EDGE_BLOCK_MS
    return if (empty > SHORTEST_EDGE_MS) empty - PRE_ROLL_MS else 0
}
