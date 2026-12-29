package dev.seal.domain

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProgressTest {
    private val untilDrop2 = track(stages = setOf(Stage.IDEA, Stage.BUILD), sections = listOf(true, true, true, true, false))

    @Test
    fun `an EP track done up to its second drop is at 54 percent`() {
        assertEquals(54, Progress.ofTrack(untilDrop2, ProjectKind.EP))
    }

    @Test
    fun `six such tracks put the EP at 46 percent`() {
        assertEquals(46, Progress.ofProject(project(), List(6) { untilDrop2 }))
    }

    @Test
    fun `every stage ticked still leaves the last 5 percent for closing`() {
        for (kind in ProjectKind.entries) {
            val all = track(stages = Stage.entries.toSet())
            assertEquals(95, Progress.ofTrack(all, kind))
            assertNull(Progress.current(all, kind))
            assertEquals(100, Progress.ofTrack(all.copy(lockedAt = NOON), kind))
        }
    }

    @Test
    fun `artwork is a stage of a single and a step of an EP`() {
        assertEquals(6, Stage.of(ProjectKind.EP).size)
        assertEquals(7, Stage.of(ProjectKind.SINGLE).size)
        val closed = listOf(track().copy(lockedAt = NOON))
        assertEquals(85, Progress.ofProject(project(), closed))
        assertEquals(95, Progress.ofProject(project().copy(orderDone = true, artworkDone = true), closed))
        assertEquals(100, Progress.ofProject(project().copy(releasedAt = NOON), closed))
    }

    @Test
    fun `an arrangement without sections is ticked as a whole`() {
        assertEquals(30, Progress.ofTrack(track(stages = setOf(Stage.ARRANGEMENT)), ProjectKind.EP))
    }

    @Test
    fun `an empty project is at zero and a single follows its track`() {
        assertEquals(0, Progress.ofProject(project(), emptyList()))
        assertEquals(10, Progress.ofProject(project(ProjectKind.SINGLE), listOf(track(stages = setOf(Stage.IDEA)))))
    }
}
