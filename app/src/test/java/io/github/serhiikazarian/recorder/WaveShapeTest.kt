package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live waveform's shape: levels, heights with room at the top, colour only where loud sound holds. */
class WaveShapeTest {
    private val quiet = FloatArray(20) { 0.1f }

    /** How hot it gets when loud sound holds for [bars] levels (60 ms each), with quiet before and after. */
    private fun held(bars: Int) = waveShape(quiet + FloatArray(bars) { 1f } + quiet).heats

    /**
     * Serj talking close to the phone, read off his 1.94 screenshot: the phone pins nearly every level at the
     * ceiling, with a few shallow dips.
     */
    private val phoneTalk = floatArrayOf(
        0.973f, 0.999f, 1f, 1f, 1f, 1f, 1f, 0.761f, 1f, 1f, 1f, 1f, 0.986f, 0.917f, 0.968f, 0.973f, 0.972f, 1f, 1f,
        1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.977f, 0.955f, 1f, 0.993f, 1f, 0.98f, 0.93f, 0.992f,
    )

    @Test
    fun silenceIsFlatAndPlain() {
        val shape = waveShape(FloatArray(30))
        assertEquals(0f, shape.heights.max(), 0f)
        assertEquals(0f, shape.heats.max(), 0f)
        assertEquals(0, waveShape(FloatArray(0)).heights.size)
    }

    @Test
    fun levelsReadEvenDecibelsAboveTheFloor() {
        assertEquals(0f, levelOf(0, LevelScale.SPEECH), 0f)
        assertEquals(1f, levelOf(32767, LevelScale.SPEECH), 0.001f)
        assertEquals(0f, levelOf(1, LevelScale.SPEECH), 0f) // far below the -48 dB floor
        assertEquals(0.5f, levelOf(2067, LevelScale.SPEECH), 0.01f) // -24 dB: halfway
        // Music reaches 72 dB deep and is lifted 8 dB: -24 dB stands at 0.78, -8 dB already at the top.
        assertEquals(0.778f, levelOf(2067, LevelScale.MUSIC), 0.01f)
        assertEquals(1f, levelOf(13045, LevelScale.MUSIC), 0.001f)
    }

    @Test
    fun barsKeepRoomAtTheTopSoLoudSpeechKeepsItsShape() {
        assertEquals(0f, barHeight(0f), 0f)
        assertEquals(1f, barHeight(1f), 0.0001f)
        // Each step down the level shrinks the bar by the same ratio: no wall near the top, no jump at the bottom.
        val heights = (0..10).map { barHeight(it / 10f) }
        assertEquals(heights.sorted(), heights)
        for (i in 1 until 10) assertTrue(heights[i + 1] - heights[i] > heights[i] - heights[i - 1])
        // Loud speech, -3 dB and -6 dB below the ceiling, draws far lower than a full-scale peak: peaks and valleys.
        assertTrue(barHeight(levelOf(23197, LevelScale.SPEECH)) < 0.65f)
        assertTrue(barHeight(levelOf(16422, LevelScale.SPEECH)) < 0.4f)
        assertTrue(barHeight(0.5f) > 0f)
    }

    @Test
    fun theRippleCutsOnlyLoudBarsAndEachBarKeepsItsOwn() {
        for (count in 0L..400L) {
            assertEquals(1f, ripple(0f, count), 0f)
            assertTrue(ripple(1f, count) in 0.54f..1f)
            assertEquals(ripple(1f, count), ripple(1f, count), 0f)
        }
        // Any word's worth of full bars gets both a peak and a valley.
        for (start in 0L..380L) {
            val wall = (start until start + 8).map { ripple(1f, it) }
            assertTrue(wall.max() - wall.min() > 0.2f)
        }
    }

    @Test
    fun musicReadsTallerThanSpeechAtTheSameLoudness() {
        for (amplitude in listOf(260, 1030, 4100, 8200)) { // -42, -30, -18, -12 dB
            val speech = barHeight(levelOf(amplitude, LevelScale.SPEECH))
            val music = barHeight(levelOf(amplitude, LevelScale.MUSIC), LevelScale.MUSIC)
            assertTrue(music > speech * 1.5f)
        }
    }

    @Test
    fun musicReactsHalfAgainStrongerThanIn254YetLoudMusicKeepsRoom() {
        // 2.54 drew music on the speech curve; quiet and middle music now stands at least half as tall again.
        for (amplitude in listOf(65, 130, 330, 1030)) { // -54, -48, -40, -30 dB
            val level = levelOf(amplitude, LevelScale.MUSIC)
            assertTrue(barHeight(level, LevelScale.MUSIC) >= 1.5f * barHeight(level))
        }
        // Still never shorter, and only music 8 dB under full scale reaches the top.
        for (step in 0..10) assertTrue(barHeight(step / 10f, LevelScale.MUSIC) >= barHeight(step / 10f))
        assertTrue(barHeight(levelOf(8200, LevelScale.MUSIC), LevelScale.MUSIC) < 0.95f) // -12 dB
        val music = waveShape(FloatArray(20) { 0.6f }, LevelScale.MUSIC).heights[10]
        assertEquals(barHeight(0.6f, LevelScale.MUSIC), music, 0.001f)
    }

    @Test
    fun heightsLeanATouchOnTheirNeighboursFromDotsToTallBars() {
        assertEquals(0f, waveShape(floatArrayOf(0f)).heights[0], 0f)
        assertEquals(1f, waveShape(FloatArray(41) { 1f }).heights[20], 0.001f) // held full: still full
        // A lone loud bar stays the tallest by far; its neighbours take a little of it.
        val lone = waveShape(FloatArray(41) { if (it == 20) 1f else 0.2f }).heights
        assertTrue(lone[20] > 0.5f)
        assertTrue(lone[19] > barHeight(0.2f) && lone[19] < lone[20] / 2)
        assertTrue(lone[21] > barHeight(0.2f) && lone[21] < lone[20] / 2)
    }

    @Test
    fun loudTalkIsNoWallEvenSmoothed() {
        // Loud words pinned near the ceiling with -3 dB dips between syllables: the dips still show clearly.
        val dip = levelOf(23197, LevelScale.SPEECH)
        val talk = FloatArray(40) { if (it % 4 == 3) dip else 1f }
        val heights = waveShape(talk).heights
        for (at in listOf(15, 19, 23)) {
            assertTrue(heights[at] < heights[at - 2] - 0.06f)
        }
    }

    @Test
    fun ordinaryCloseTalkStaysAlmostWhite() {
        assertTrue(waveShape(quiet + phoneTalk + quiet).heats.max() < 2f) // yellow tips at most, never an orange top
        assertEquals(0f, held(12).max(), 0f) // 0.7 s without a pause: plain
        assertEquals(0f, waveShape(FloatArray(41) { if (it == 20) 1f else 0.2f }).heats.max(), 0f)
    }

    @Test
    fun colourClimbsOnlyWhileLoudSoundHolds() {
        val hottest = listOf(12, 20, 30, 35, 45, 60).map { held(it).max() }
        assertEquals(hottest.sorted(), hottest)
        assertTrue(hottest[2] > 1f && hottest[2] < 2.5f) // 1.8 s: yellow going orange
        assertEquals(FULL_HEAT, hottest.last(), 0f) // 3.6 s: red all through
        val natural = FloatArray(60) { floatArrayOf(0.75f, 0.7f, 0.78f, 0.6f, 0.72f, 0.79f, 0.5f, 0.3f)[it % 8] }
        assertEquals(0f, waveShape(natural).heats.max(), 0f)
    }

    @Test
    fun theHottestBarStandsAmongCoolerAndCoolerOnes() {
        val heats = held(35)
        val peak = heats.indices.maxByOrNull { heats[it] }!!
        for (i in 0 until heats.size - 1) {
            assertTrue(if (i < peak) heats[i] <= heats[i + 1] else heats[i] >= heats[i + 1])
        }
    }

    @Test
    fun aQuieterBarBetweenHotOnesIsNeverLeftPlain() {
        val at = quiet.size + 30
        for (dip in listOf(0.95f, 0.9f, 0.8f, 0.5f)) {
            val heats = waveShape(quiet + FloatArray(30) { 1f } + dip + FloatArray(30) { 1f } + quiet).heats
            assertTrue(heats[at] > 0.5f)
            // No bar is more than one colour step cooler than the cooler of its two neighbours.
            for (i in 1 until heats.size - 1) {
                assertTrue(heats[i] >= minOf(heats[i - 1], heats[i + 1]) - 1f)
            }
            // Between red bars, a bar a little quieter is still orange at least.
            if (dip == 0.9f) assertTrue(heats[at] > 2f)
        }
    }

    @Test
    fun aBarIsOneColourUpToYellowAndNeverWhiteInside() {
        for (fromHeart in listOf(0f, 0.5f, 1f)) {
            assertEquals(0.5f, heatAt(0.5f, fromHeart), 0f) // a warming bar: one tint all through
            assertEquals(1f, heatAt(1f, fromHeart), 0f) // yellow all through
        }
        assertEquals(1f, heatAt(1.5f, 0f), 0f) // hotter: a yellow heart, never white
        assertEquals(1.5f, heatAt(1.5f, 1f), 0f) // under orange-going tips
        assertEquals(1f, heatAt(2f, 0f), 0f) // orange tips over a yellow heart
        assertEquals(3f, heatAt(FULL_HEAT, 0f), 0f) // red all through
        assertTrue(heatAt(2f, 0.5f) < 1.25f) // the colour keeps to the tips
    }

    @Test
    fun theUnheardPastIsMirroredFromTheOldestLevel() {
        val heard = FloatArray(12) { it / 12f }
        val shown = echoPast(heard, recorded = 30)
        // Oldest first: there and back through the heard levels, then the heard ones themselves.
        val expected = heard.toList().takeLast(6) + heard.reversed() + heard.toList()
        assertEquals(expected, shown.toList())
    }

    @Test
    fun nothingIsEchoedUntilItsSourceHasCome() {
        val heard = floatArrayOf(0.1f, 0.2f, 0.3f)
        assertTrue(echoPast(heard, recorded = 100) === heard)
    }

    @Test
    fun onceItsSourceHasComeTheEchoNeverChanges() {
        val heard = FloatArray(12) { it / 12f }
        val before = echoPast(heard, recorded = 100)
        val after = echoPast(heard + 0.9f, recorded = 101)
        // One more bar on the right; everything before it the same.
        assertEquals(before.toList(), after.toList().dropLast(1))
    }

    @Test
    fun aTakeHeardFromItsStartIsLeftAsItIs() {
        val heard = floatArrayOf(0.5f, 0.6f)
        assertTrue(echoPast(heard, recorded = 2) === heard)
        assertEquals(0, echoPast(FloatArray(0), recorded = 50).size)
    }
}
