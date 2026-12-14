package io.github.serhiikazarian.recorder.ui

/** How many bars the live strip runs behind the newest level, so a level that comes late never stops it. */
private const val LEAD_BARS = 1f

/** How much the strip's pace leans per bar it is off [LEAD_BARS], as a share of the pace. */
private const val LEAN = 0.1f

/** The most the pace ever bends, as a share of it: too little to see. */
private const val MAX_BEND = 0.1f

/** How many bars behind the strip may fall (after a stall) before it jumps back to [LEAD_BARS]. */
internal const val MAX_BEHIND_BARS = 4

/** How much each new gap between levels counts towards the cadence the strip runs at. */
private const val CADENCE_WEIGHT = 0.1f

/**
 * Where the live waveform strip is while new levels come in [stepMs] apart, near enough: how many bars it still sits
 * to the right of where it rests. It runs on the frame clock at the levels' measured cadence, [LEAD_BARS] behind the
 * newest, and a level's timing only bends that pace a little, so a level that comes early or late never makes the
 * strip stop or lurch (Serj: "it's a bit jittery").
 */
internal class LiveGlide(private val stepMs: Float) {
    /** Bars still to glide left. */
    var behind = 0f
        private set
    private var cadence = stepMs
    private var arrivedAt: Long? = null
    private var lastFrame: Long? = null

    /** A new level came in at [nowMs]: the strip now sits one more bar to the right. */
    fun arrive(nowMs: Long) {
        // A pause or a stall says nothing of the cadence.
        val gap = arrivedAt?.let { nowMs - it }
        if (gap != null && gap < MAX_BEHIND_BARS * stepMs) cadence += (gap - cadence) * CADENCE_WEIGHT
        arrivedAt = nowMs
        behind = if (behind + 1 > MAX_BEHIND_BARS) LEAD_BARS else behind + 1
    }

    /** How far behind the strip is at the frame drawn at [frameMs]. */
    fun at(frameMs: Long): Float {
        val elapsed = lastFrame?.let { frameMs - it } ?: 0L
        val bend = ((behind - LEAD_BARS) * LEAN).coerceIn(-MAX_BEND, MAX_BEND)
        behind = (behind - elapsed * (1 + bend) / cadence).coerceAtLeast(0f)
        // Come to rest, the next level starts the clock afresh rather than counting the wait as glide.
        lastFrame = if (behind > 0f) frameMs else null
        return behind
    }
}
