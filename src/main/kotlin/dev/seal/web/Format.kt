package dev.seal.web

import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How dates, lengths and counts read on the page; templates call it as `@fmt`. */
@Component("fmt")
class Format(
    private val clock: Clock,
) {
    fun length(seconds: Double): String {
        val whole = seconds.toInt()
        return "%d:%02d".format(whole / MINUTE, whole % MINUTE)
    }

    fun day(day: LocalDate): String = day.format(if (day.year == LocalDate.now(clock).year) SHORT else LONG)

    fun day(time: LocalDateTime): String = day(time.toLocalDate())

    fun weekday(day: LocalDate): String = "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${day(day)}"

    fun time(time: LocalDateTime): String = "${day(time)}, ${time.format(HOUR)}"

    fun ago(time: LocalDateTime?): String {
        if (time == null) return "never"
        return when (val days = ChronoUnit.DAYS.between(time.toLocalDate(), LocalDate.now(clock))) {
            0L -> "today"
            1L -> "yesterday"
            in 2L..<TWO_MONTHS -> "$days days ago"
            in TWO_MONTHS..<TWO_YEARS -> "${days / MONTH} months ago"
            else -> "${days / YEAR} years ago"
        }
    }

    /** "1 h 50", or "45 min" when it is less than an hour. */
    fun duration(seconds: Int): String {
        val minutes = seconds / MINUTE
        return if (minutes < MINUTE) "$minutes min" else "${minutes / MINUTE} h" + (minutes % MINUTE).let { if (it > 0) " $it" else "" }
    }

    fun count(
        number: Number,
        one: String,
    ): String = if (number.toLong() == 1L) "1 $one" else "$number ${one}s"

    private companion object {
        const val MINUTE = 60
        const val MONTH = 30L
        const val TWO_MONTHS = 60L
        const val YEAR = 365L
        const val TWO_YEARS = 2 * YEAR
        val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    }
}
