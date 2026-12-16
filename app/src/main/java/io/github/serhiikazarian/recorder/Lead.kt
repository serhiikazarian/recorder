package io.github.serhiikazarian.recorder

/*
 * How far an overdub's part stands over its song, in dB, on top of the balance [gains] gives it ([PART_OVER_BACKING]),
 * from what YAMNet heard in the part and in the song: one table of ratios in place of rules on and off (Serj, 4.97:
 * "turn this 6 rules into ratios wherever possible and create neat and straightforward system").
 *
 *   part         its lead over the song
 *   sung         down [SUNG_DOWN_DB], [SUNG_GAPS_DB] more in the song's gaps, and up to [SUNG_OVER_PLAYED_DB] more
 *                over a song of instruments; the song turned down [SUNG_SONG_BACK_DB] less ([songBackDb])
 *   played       up [PLAYED_OVER_DB], up to [PLAYED_OVER_PLAYED_DB] more over a song of instruments, up to
 *                [SPIKY_CUT_DB] less the further its peaks stand over its loudness ([spikyCutDb]), and nudged by its
 *                instrument where the song has none of it ([NUDGES])
 *   in between   the two blended by how played it is ([Lead.played]); the song's room echo taken out by as much
 *
 * Below the song the part comes down, over it the song does: neither is raised for it. How surely anything is in the
 * take at all ([Lead.presence]) scales both gains: an empty take leaves the song as it was. Pure, so tests run it.
 */

/** A played part (an instrument) stands this much over the song, in dB (4.85: "drastically shift the ratio")... */
internal const val PLAYED_OVER_DB = 15f

/** ...and up to this more over a song of instruments (Serj, 5.34: "New part should be a little louder"). */
private const val PLAYED_OVER_PLAYED_DB = 2f

/** A sung part comes down this much (4.79: "vocal -3", 3 dB then; 5.33: "bring down vocals ... 2 db")... */
private const val SUNG_DOWN_DB = 8f

/** ...and up to this more in the song's gaps (after 4.69: "keep that gap rule with stronger lowering of vocals")... */
private const val SUNG_GAPS_DB = 5f

/** ...from when it stands this much further out in its own pitches than over all... */
private const val GAPS_FROM_DB = 3f

/** ...all of it from this much. A guitar over guitars stays at 0 to 2 dB, a voice over them 5 to 12... */
private const val GAPS_FULL_DB = 9f

/** ...and up to this more over a song of instruments only (Serj, 4.97: "vocal over instrument ... a little quiter"). */
private const val SUNG_OVER_PLAYED_DB = 2f

/**
 * Under a sung part the song is turned down this much less, never past its own level (Serj, 5.32: "bring back a bit
 * of backing track's loudness so balance shifts a little"); a played part's song stays as it was.
 */
private const val SUNG_SONG_BACK_DB = 3f

/**
 * A played part whose peaks stand this far over its loudness (crest, dB) starts coming down: a strummed or picked
 * guitar, a voice, a piano stay under it (Serj, 4.97: "Drums usually scream over everything")...
 */
private const val SPIKY_FROM_DB = 18f

/** ...by all of [SPIKY_CUT_DB] from this crest, a drum kit's hits... */
private const val SPIKY_FULL_DB = 26f

/** ...this much. */
private const val SPIKY_CUT_DB = 6f

/**
 * A played part's nudge in dB, by its instrument, where the song has none of that instrument: what neither its peaks
 * nor the ear's measure ([heard]) catches.
 */
private val NUDGES = mapOf(
    Family.KEYS to 2f, // Serj, 4.97: "piano over guitar sounds a tiny bit louder"
    Family.BASS to 3f, // the ear hears 40 to 100 Hz far quieter than K-weighting counts it
)

/**
 * What an overdub's mix goes by, each 0 to 1 bar [nudge] (dB): how [played] its part is (0 sung), how surely anything
 * is in it ([presence]), and how much the song is instruments rather than a voice ([songPlayed]). Always passed by
 * name: side by side, swapped, they compile.
 */
internal data class Lead(
    val played: Float = 1f,
    val presence: Float = 1f,
    val songPlayed: Float = 0f,
    val nudge: Float = 0f,
) {
    /**
     * The part's lead over the song, in dB, when it stands [gaps] dB further out in its own pitches than over all, and
     * its peaks [crest] dB over its loudness.
     */
    fun db(gaps: Float, crest: Float = 0f): Float {
        val sung = -(sungTrimDb(gaps) + SUNG_OVER_PLAYED_DB * songPlayed)
        return (1 - played) * sung +
            played * (PLAYED_OVER_DB + PLAYED_OVER_PLAYED_DB * songPlayed + nudge - spikyCutDb(crest))
    }

    /** How much less, in dB, the song is turned down, as much as the part is sung: 0 for a played one. */
    fun songBackDb() = (1 - played) * SUNG_SONG_BACK_DB

    companion object {
        /** From how [played] the part is and what YAMNet heard in the [part] and the [song]; without it, as before. */
        fun of(played: Float, part: Hearing?, song: Hearing?) = Lead(
            played = played,
            presence = part?.presence() ?: 1f,
            songPlayed = song?.instruments() ?: 0f,
            nudge = part?.let { nudge(it, song) } ?: 0f,
        )
    }
}

/** How far, in dB, a sung part comes down when it stands [gaps] dB further out in its own pitches than over all. */
internal fun sungTrimDb(gaps: Float): Float {
    // A song silent wherever the part sounds tells of no gaps (endless less endless): the plain step only.
    val share = if (gaps.isNaN()) 0f else ((gaps - GAPS_FROM_DB) / (GAPS_FULL_DB - GAPS_FROM_DB)).coerceIn(0f, 1f)
    return SUNG_DOWN_DB + SUNG_GAPS_DB * share
}

/** How far, in dB, a played part whose peaks stand [crest] dB over its loudness comes down: spiky hits scream. */
internal fun spikyCutDb(crest: Float): Float =
    SPIKY_CUT_DB * ((crest - SPIKY_FROM_DB) / (SPIKY_FULL_DB - SPIKY_FROM_DB)).coerceIn(0f, 1f)

/**
 * The [part]'s nudge ([NUDGES]): each instrument's by its share of what is played, less as much as the [song] has
 * that instrument too (piano over piano stays as it is).
 */
private fun nudge(part: Hearing, song: Hearing?): Float {
    val heard = PLAYS.sumOf { part[it] / it.bar.toDouble() }
    if (heard == 0.0) return 0f
    return NUDGES.entries.sumOf { (family, db) ->
        val has = song?.let { it[family] / family.bar }?.coerceAtMost(1f) ?: 0f
        part[family] / family.bar / heard * db * (1 - has)
    }.toFloat()
}
