package dev.seal.domain

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class DrawingTest {
    private fun track(
        starts: List<Double?>,
        done: Int,
    ) = track().copy(sections = starts.mapIndexed { i, at -> Section(i.toLong(), "Part $i", i < done, at) })

    @Test
    fun `an outline keeps the loudest of each stretch`() {
        assertEquals(listOf(9, 5, 7), Drawing.outline(listOf(1, 9, 5, 2, 7, 0), points = 3))
        assertEquals(listOf(1, 2), Drawing.outline(listOf(1, 2), points = 3))
    }

    @Test
    fun `a track is written up to the first section after what is done`() {
        val starts = listOf(0.0, 20.0, 50.0, 80.0)
        assertEquals(0.2, Drawing.written(track(starts, done = 0), 100.0))
        assertEquals(0.5, Drawing.written(track(starts, done = 2), 100.0))
        assertEquals(1.0, Drawing.written(track(starts, done = 4), 100.0))
        assertEquals(1.0, Drawing.written(track(starts, done = 3), 60.0))
    }

    @Test
    fun `without section times the whole export counts`() {
        assertEquals(1.0, Drawing.written(track(listOf(null, null), done = 1), 100.0))
        assertEquals(1.0, Drawing.written(track(), 100.0))
        assertEquals(1.0, Drawing.written(track(listOf(0.0, 20.0), done = 0).copy(lockedAt = NOON), 100.0))
    }
}
