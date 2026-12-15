package io.github.serhiikazarian.recorder

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** How often a level is read while a screen shows the waveform, in ms. */
private const val LEVEL_INTERVAL_MS = 60L

/** How many levels the waveform keeps. */
private const val MAX_LEVELS = 240

/** While no screen shows the waveform: how many times slower levels are read, each drawn as that many. */
private const val AWAY_STEPS = 4

/** The crescendo a screen opens on mid-take: over how many of the newest bars it rises, from what height. */
private const val CRESCENDO_BARS = 40
private const val CRESCENDO_FLOOR = 0.15f

/** The live waveform of the take being recorded: fed by [RecordingService], read through [Recorder.levels]. */
internal object LiveLevels {
    private val mutableLevels = MutableStateFlow(FloatArray(0))

    /** Recent input levels, oldest first, each 0..1. */
    val levels: StateFlow<FloatArray> = mutableLevels.asStateFlow()

    fun clear() {
        mutableLevels.value = FloatArray(0)
    }

    /**
     * Feeds the on-screen waveform from [readAmplitude] (the loudest since last asked) while [active] gives the take,
     * till it gives none. While no
     * screen shows it, levels are read [AWAY_STEPS] times slower and kept as a legato line rising into the present
     * ([crescendo]), so a screen opened mid-take finds it ready (Serj: "not at the moment of the switch"); the live
     * levels then run on from it.
     */
    suspend fun feed(readAmplitude: () -> Int, active: () -> RecState.Active?) {
        var heard = levels.value
        mutableLevels.subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .collectLatest { watched ->
                val steps = if (watched) 1 else AWAY_STEPS
                readAmplitude() // resets the peak accumulated before
                while (true) {
                    delay(LEVEL_INTERVAL_MS * steps)
                    val active = active() ?: break
                    if (active.paused) continue
                    val level = levelOf(readAmplitude(), active.scale)
                    heard = appendLegato(heard, level, steps, MAX_LEVELS)
                    mutableLevels.value = if (watched) {
                        appendLevel(levels.value, level, MAX_LEVELS)
                    } else {
                        crescendo(heard, CRESCENDO_BARS, CRESCENDO_FLOOR)
                    }
                }
            }
    }
}
