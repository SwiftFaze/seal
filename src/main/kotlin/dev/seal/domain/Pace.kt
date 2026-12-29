package dev.seal.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.roundToInt

data class DayPercent(
    val day: LocalDate,
    val percent: Int,
)

/**
 * Where a project stands against its deadline. [planned] is where a steady pace would be today; [landsOn] is where the
 * pace so far leads, null until there are two weeks of progress to judge by.
 */
data class Pace(
    val planned: Int,
    val actual: Int,
    val daysLeft: Long,
    val landsOn: LocalDate?,
    val daysLate: Long,
) {
    val behind: Boolean get() = planned - actual > TOLERANCE || daysLeft < 0

    companion object {
        private const val FULL = 100
        private const val TOLERANCE = 5
        private const val ENOUGH_DAYS = 14

        /** Projections past this are noise ("in 40 years"), so they are capped. */
        private const val HORIZON_DAYS = 3650.0

        /** [first] is the project's first logged day: the baseline that progress is measured from. */
        fun of(
            first: DayPercent,
            today: DayPercent,
            deadline: LocalDate,
        ): Pace {
            val elapsed = ChronoUnit.DAYS.between(first.day, today.day)
            val whole = ChronoUnit.DAYS.between(first.day, deadline).coerceAtLeast(1)
            val planned = first.percent + (FULL - first.percent) * (elapsed.toDouble() / whole).coerceIn(0.0, 1.0)
            val gained = today.percent - first.percent
            val landsOn =
                if (elapsed < ENOUGH_DAYS || gained <= 0) {
                    null
                } else {
                    val days = ceil((FULL - today.percent) * elapsed.toDouble() / gained)
                    today.day.plusDays(days.coerceAtMost(HORIZON_DAYS).toLong())
                }
            return Pace(
                planned = planned.roundToInt(),
                actual = today.percent,
                daysLeft = ChronoUnit.DAYS.between(today.day, deadline),
                landsOn = landsOn,
                daysLate = landsOn?.let { ChronoUnit.DAYS.between(deadline, it) } ?: 0,
            )
        }
    }
}
