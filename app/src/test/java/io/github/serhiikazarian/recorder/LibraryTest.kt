package io.github.serhiikazarian.recorder

import io.github.serhiikazarian.recorder.ui.PlaybackUi
import io.github.serhiikazarian.recorder.ui.stillLeaving
import org.junit.Assert.assertEquals
import org.junit.Test

/** The playing row that leaves the list in one move when its recording is deleted (1.43). */
class LibraryTest {
    @Test
    fun aHeldRowKeepsItsPositionWhenThePlayerLetsGo() {
        var playerAt = 16_520L
        val held = PlaybackUi(id = 1, playing = true, positionMs = { playerAt }, durationMs = 45_000).frozen()
        playerAt = 0 // the player closes
        assertEquals(16_520L, held.positionMs())
        assertEquals(1L, held.id)
        assertEquals(45_000L, held.durationMs)
    }

    @Test
    fun aRowIsHeldOnlyWhileItsRecordingIsGone() {
        val held = mapOf(1L to "row 1", 2L to "row 2")
        // Recording 1 was deleted; recording 2 is still listed, so deleting it failed and it lets go.
        assertEquals(mapOf(1L to "row 1"), held.stillLeaving(listed = setOf(2L, 3L)))
        assertEquals(held, held.stillLeaving(listed = setOf(3L)))
    }
}
