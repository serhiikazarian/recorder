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
 * Trim marks an empty end only when it is at least this share of the recording, so no sliver is proposed (Serj: "not
 * propose trimming micro endings and micro beginnings")...
 */
private const val MARKED_SHARE = 0.03

/** ...and never one shorter than this, in ms (Serj: cutting "1,5 second parts" is "redundant")... */
private const val SHORTEST_MARKED_MS = 3_000L

/** ...while one this long, in ms, is marked however long the recording. */
private const val ALWAYS_MARKED_MS = 5_000L

/**
 * A block this far under the end's loud middle, in dB, is silence however YAMNet hears it: mumbling, hiss or a last
 * chord's dying ring, ten times shorter on the waveform than the voice or music (Serj: "It's all visible on the
 * waveform"). No nearer: a voice's soft first moments, 15 dB under (5.00), stay sound.
 */
private const val UNDER_MIDDLE_DB = 20.0

/** The loud middle is as loud as the loudest this share of an end's blocks. */
private const val MIDDLE_SHARE = 0.1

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

/** The record tap's knock lies this near the end, in ms, hidden under the handle's line... */
private const val KNOCK_MS = 300

/**
 * ...and a loud block there counts as sound only if it goes on: loud again somewhere from [EDGE_HOP_MS] to this long
 * after it, in ms. The knock does not, so it is not taken for the sound when the level alone decides. Further in, a
 * short word before a pause ("Okay.") is sound as ever.
 */
private const val GOES_ON_MS = 1_500

/** An end's sound is weighed in blocks this long, in ms... */
internal const val EDGE_BLOCK_MS = 50

/** ...and heard by YAMNet in slices starting this far apart, in ms. */
internal const val EDGE_HOP_MS = 500

/**
 * How long the empty stretch at one end of a recording is, in ms, read inward from that end: [levels] is each
 * [EDGE_BLOCK_MS] block's level in dB, the outermost first, and [sounding] whether YAMNet hears a voice or music in
 * the slice that begins [EDGE_HOP_MS] times its index in (null without YAMNet: any sound will do). The first block
 * [GATE_DB] over the room ([ROOM_MS]) and less than [UNDER_MIDDLE_DB] under the loud middle ([MIDDLE_SHARE]), heard
 * as sounding in its slice and the next one too, and, within [KNOCK_MS] of the end, loud again within
 * [GOES_ON_MS], is heard as sound: a voice or
 * music goes on, where the record tap's knock, heard as a drum for a moment, does not. When YAMNet hears a voice or
 * music in no two slices running, which can come down to where its slices fall (Serj's 5.15 take: heard read from
 * its end, not from its start, so only its end showed red), the level alone decides, as without YAMNet. The sound began where the loud
 * blocks right before it began, gaps under [SOUND_GAP_MS] bridged (Serj, 4.99: "start suggestion proposed to cut too
 * much"). Empty up to there for more than
 * [SHORTEST_EDGE_MS], the empty end stops [PRE_ROLL_MS] short of it, so no first syllable is cut; otherwise, or when
 * nothing is loud, 0.
 */
internal fun emptyEdgeMs(levels: DoubleArray, sounding: ((Int) -> Boolean)?): Long {
    if (levels.isEmpty()) return 0
    val sorted = levels.sorted()
    val room = maxOf(sorted[minOf(ROOM_MS / EDGE_BLOCK_MS, levels.size) - 1], QUIETEST_ROOM_DB)
    val quietestSound = maxOf(room + GATE_DB, sorted[((1 - MIDDLE_SHARE) * levels.size).toInt()] - UNDER_MIDDLE_DB)
    val blocksPerHop = EDGE_HOP_MS / EDGE_BLOCK_MS
    val heard = HashMap<Int, Boolean>()

    // Heard in the slice that starts at or just before the block, and still in the next one, half a second on.
    fun sounds(block: Int) = sounding == null ||
        (block / blocksPerHop..block / blocksPerHop + 1).all { heard.getOrPut(it) { sounding(it) } }

    fun loud(block: Int) = levels[block] >= quietestSound

    fun goesOn(block: Int) = block >= KNOCK_MS / EDGE_BLOCK_MS ||
        (block + blocksPerHop until minOf(block + GOES_ON_MS / EDGE_BLOCK_MS, levels.size)).any { loud(it) }

    val heardAt = levels.indices.firstOrNull { loud(it) && goesOn(it) && sounds(it) }
        ?: levels.indices.firstOrNull { loud(it) && goesOn(it) }
        ?: return 0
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

/** Whether an empty end [edgeMs] long is worth marking in a recording [durationMs] long ([MARKED_SHARE], 3 to 5 s). */
internal fun worthMarking(edgeMs: Long, durationMs: Long): Boolean =
    edgeMs >= (durationMs * MARKED_SHARE).toLong().coerceIn(SHORTEST_MARKED_MS, ALWAYS_MARKED_MS)
