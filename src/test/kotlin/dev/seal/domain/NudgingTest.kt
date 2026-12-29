package dev.seal.domain

import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NudgingTest {
    private val evening = NOON.withHour(18)
    private val today = evening.toLocalDate()
    private val promise = Commitment(1, null, "Finish the mix", NOON.minusDays(6), today, null)
    private val idle = track(7).copy(focusedAt = NOON.minusDays(30), lastSavedAt = NOON.minusDays(8))
    private val behind = project() to Pace(planned = 60, actual = 40, daysLeft = 10, landsOn = null, daysLate = 0)
    private val quiet = Situation(null, emptyList(), emptyList(), emptyList())

    private fun pick(
        situation: Situation,
        sent: List<SentNudge> = emptyList(),
    ) = Nudging.pick(evening, situation, sent)

    @Test
    fun `says nothing when there is nothing to say`() = assertNull(pick(quiet))

    @Test
    fun `the check-in goes first, then a reopened track, an idle one and the deadline`() {
        val all = Situation(promise, listOf(track(3)), listOf(idle), listOf(behind))
        assertEquals("check-in", pick(all)?.subject)
        assertEquals("reopened-3", pick(all.copy(dueCommitment = null))?.subject)
        assertEquals("idle-7", pick(quiet.copy(focused = listOf(idle), behind = listOf(behind)))?.subject)
        assertContains(assertNotNull(pick(quiet.copy(behind = listOf(behind)))).message, "should be at 60%")
    }

    @Test
    fun `waits for the evening and says one thing a day`() {
        val situation = quiet.copy(dueCommitment = promise)
        assertNull(Nudging.pick(NOON, situation, emptyList()))
        assertNull(pick(situation, listOf(SentNudge(today, "idle-7"))))
        assertEquals("check-in", pick(situation, listOf(SentNudge(today.minusDays(1), "check-in")))?.subject)
    }

    @Test
    fun `leaves a subject alone for a while and moves on to the next`() {
        val situation = quiet.copy(focused = listOf(idle), behind = listOf(behind))
        assertEquals("behind-1", pick(situation, listOf(SentNudge(today.minusDays(2), "idle-7")))?.subject)
        assertEquals("idle-7", pick(situation, listOf(SentNudge(today.minusDays(3), "idle-7")))?.subject)
    }

    @Test
    fun `a track that just came into focus is not idle yet`() {
        assertNull(pick(quiet.copy(focused = listOf(idle.copy(focusedAt = NOON.minusDays(2))))))
    }

    @Test
    fun `a passed date is named as such`() {
        val late = project() to Pace(100, 80, -3, null, 0)
        assertContains(assertNotNull(pick(quiet.copy(behind = listOf(late)))).message, "due 3 days ago")
    }

    @Test
    fun `the check-in is the next Sunday, never the same day`() {
        val sunday = LocalDate.parse("2027-01-10")
        assertEquals(sunday, Week.nextCheckIn(LocalDate.parse("2027-01-06")))
        assertEquals(sunday.plusDays(7), Week.nextCheckIn(sunday))
    }
}
