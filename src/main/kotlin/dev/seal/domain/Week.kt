package dev.seal.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The weekly check-in falls on Sunday and waits there until it is answered. */
object Week {
    fun nextCheckIn(today: LocalDate): LocalDate = today.with(TemporalAdjusters.next(DayOfWeek.SUNDAY))

    fun start(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun isDue(
        commitment: Commitment,
        today: LocalDate,
    ): Boolean = commitment.outcome == null && !today.isBefore(commitment.dueOn)
}
