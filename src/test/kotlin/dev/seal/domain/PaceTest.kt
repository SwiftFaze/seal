package dev.seal.domain

import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaceTest {
    private val start = LocalDate.parse("2027-01-01")
    private val deadline = start.plusDays(100)

    private fun pace(
        day: Long,
        percent: Int,
    ) = Pace.of(DayPercent(start, 40), DayPercent(start.plusDays(day), percent), deadline)

    @Test
    fun `the plan climbs steadily from where the project started`() {
        assertEquals(40, pace(0, 40).planned)
        assertEquals(70, pace(50, 70).planned)
        assertEquals(100, pace(120, 70).planned)
    }

    @Test
    fun `half the needed progress lands late`() {
        // 10% in 30 days leaves 50% to go: 150 more days, day 180 of 100.
        val pace = pace(30, 50)
        assertEquals(start.plusDays(180), pace.landsOn)
        assertEquals(80, pace.daysLate)
        assertTrue(pace.behind)
    }

    @Test
    fun `nothing is predicted before two weeks or without progress`() {
        assertNull(pace(13, 60).landsOn)
        assertNull(pace(30, 40).landsOn)
        assertNull(pace(30, 35).landsOn)
    }

    @Test
    fun `a little under the plan is not behind, but past the date always is`() {
        assertFalse(pace(50, 65).behind)
        assertTrue(pace(50, 64).behind)
        assertTrue(pace(101, 99).behind)
    }
}
