package io.github.serhiikazarian.recorder

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A sound this many dB over the room's own is loud enough to be judged. */
internal const val GATE_DB = 10.0

/** The quietest the room is taken to be, in dB of full scale: a hushed room's breath or hum stays under the gate. */
internal const val QUIETEST_ROOM_DB = -60.0

/** How fast the room's level follows a louder room, in dB a hop; a quieter one it follows at once. */
private const val FLOOR_RISE_DB = 0.5

/** Quiet hops in a row that end a loud stretch never heard as a voice or music: the next loud one starts afresh. */
private const val ONSET_HOLD_HOPS = 4

/** Kept before the first sound, in ms, so its first syllable or note is never cut. */
internal const val PRE_ROLL_MS = 500L

/**
 * When a take started on sound begins (the countdown's): listened to hop by hop, a sound clearly over the room's own
 * level is judged by YAMNet, and the first one heard as a voice or music starts the take, [PRE_ROLL_MS] before its
 * loud stretch began. Pure, so the tests run it.
 */
internal class StartRules {
    private var floorDb = QUIETEST_ROOM_DB
    private var onsetAt: Long? = null
    private var quietHops = 0

    /** Where the take starts once the sound judged now is heard as a voice or music: before its loud stretch. */
    val startAt: Long? get() = onsetAt?.minus(PRE_ROLL_MS)

    /** A hop of sound at [db] that began at [at] ms: whether there is a loud stretch to judge now. */
    fun hop(db: Double, at: Long): Boolean {
        val loud = db >= floorDb + GATE_DB
        floorDb = max(min(db, floorDb + FLOOR_RISE_DB), QUIETEST_ROOM_DB)
        if (loud) {
            if (onsetAt == null) onsetAt = at
            quietHops = 0
        } else if (onsetAt != null && ++quietHops >= ONSET_HOLD_HOPS) {
            onsetAt = null
        }
        return onsetAt != null
    }
}

/** How loud the first [count] of [samples] (-1 to 1) are, in dB of full scale; silence is far below any bar. */
internal fun levelDb(samples: FloatArray, count: Int): Double {
    var power = 0.0
    for (i in 0 until count) power += samples[i] * samples[i]
    return 20 * log10(sqrt(power / count.coerceAtLeast(1)) + 1e-9)
}
