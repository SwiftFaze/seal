package dev.seal.web

import dev.seal.domain.Outcome
import dev.seal.domain.Project
import dev.seal.service.CheckInService
import dev.seal.service.Diary
import dev.seal.service.Span
import dev.seal.service.TrackWork
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A day in the year's calendar; [level] is its shade. */
data class HeatDay(
    val level: String,
    val title: String,
)

/** Where a month starts under the calendar. */
data class HeatMonth(
    val name: String,
    val week: Int,
)

/** A track, and its share of the work next to the one with the most. */
data class MostWorked(
    val trackId: Long,
    val name: String,
    val width: Int,
    val value: String,
)

@Controller
class YearController(
    private val diary: Diary,
    private val versions: VersionStore,
    private val projects: ProjectStore,
    private val tracks: TrackStore,
    private val checkIn: CheckInService,
    private val format: Format,
    private val clock: Clock,
) {
    @GetMapping("/year")
    fun page(
        @RequestParam(required = false) year: Int?,
        model: Model,
    ): String {
        val thisYear = LocalDate.now(clock).year
        val out = projects.all().filter { it.releasedAt != null }.sortedByDescending { it.releasedAt }
        val first = listOfNotNull(diary.firstSave()?.year, diary.measuredSince()?.year, out.lastOrNull()?.releasedAt?.year, thisYear).min()
        val shown = (year ?: thisYear).coerceIn(first, thisYear)
        // Time is only known from when Seal began to measure it; before that, the days of the saves are.
        val measured = shown == thisYear || (diary.measuredSince()?.year ?: thisYear) <= shown
        val span = span(shown)
        val released = out.filter { it.releasedAt?.year == shown }
        model.addAttribute("year", shown)
        model.addAttribute("before", (shown - 1).takeIf { it >= first })
        model.addAttribute("after", (shown + 1).takeIf { it <= thisYear })
        model.addAttribute("measured", measured)
        model.addAttribute("figures", figures(shown, measured, released))
        addCalendar(model, span, measured)
        model.addAttribute("bars", months(span, measured))
        model.addAttribute("most", most(span, measured))
        model.addAttribute("released", released)
        model.addAttribute("sundays", sundays(shown))
        return "year"
    }

    private fun span(year: Int) = Span(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))

    private fun figures(
        year: Int,
        measured: Boolean,
        released: List<Project>,
    ): List<Figure> {
        val span = span(year)
        val days = diary.daysWorked(span).size
        val before = diary.daysWorked(span(year - 1)).size
        val worked = Figure.count(days, "day worked", "days worked")
        return listOfNotNull(
            if (measured) Figure.time(diary.secondsPerDay(span).values.sum(), "in Live", whole = true) else null,
            if (before > 0) worked.copy(label = "${worked.label}, $before in ${year - 1}") else worked,
            Figure.count(released.size, "release"),
            Figure.count(versions.countBetween(span.first, span.until), "export"),
        )
    }

    private fun addCalendar(
        model: Model,
        span: Span,
        measured: Boolean,
    ) {
        val lead = span.first.dayOfWeek.value - 1
        val worked = diary.daysWorked(span)
        val seconds = diary.secondsPerDay(span)
        val days = span.first.datesUntil(span.until).toList()
        model.addAttribute("lead", lead)
        model.addAttribute("weeks", (lead + days.size + DAYS - 1) / DAYS)
        model.addAttribute("days", days.map { heat(it, it in worked, seconds[it] ?: 0, measured) })
        model.addAttribute("months", Month.entries.map { HeatMonth(short(it), (lead + firstDayOf(it, span)) / DAYS + 1) })
    }

    private fun firstDayOf(
        month: Month,
        span: Span,
    ) = span.first.withMonth(month.value).dayOfYear - 1

    private fun heat(
        day: LocalDate,
        worked: Boolean,
        seconds: Int,
        measured: Boolean,
    ): HeatDay {
        val level =
            when {
                day > LocalDate.now(clock) -> "later"
                !worked -> ""
                !measured || seconds >= LONG_DAY -> "c"
                seconds >= HOUR -> "b"
                else -> "a"
            }
        return HeatDay(level, format.day(day) + if (seconds > 0) ", ${format.duration(seconds)}" else "")
    }

    private fun months(
        span: Span,
        measured: Boolean,
    ): List<Column> {
        val perMonth =
            if (measured) {
                diary
                    .secondsPerDay(span)
                    .entries
                    .groupingBy { it.key.month }
                    .fold(0) { sum, (_, seconds) -> sum + seconds }
            } else {
                diary.daysWorked(span).groupingBy { it.month }.eachCount()
            }
        val most = perMonth.values.maxOrNull() ?: 0
        return Month.entries.map {
            val value = perMonth[it] ?: 0
            Column(short(it), if (measured) hours(value) else shown(value), Column.height(value, most))
        }
    }

    private fun hours(seconds: Int) = if (seconds in 1..<HOUR) "<1" else shown((seconds.toDouble() / HOUR).roundToInt())

    private fun shown(number: Int) = if (number == 0) "" else "$number"

    private fun most(
        span: Span,
        measured: Boolean,
    ): List<MostWorked> {
        val of = { work: TrackWork -> if (measured) work.seconds else work.days }
        val top =
            diary
                .perTrack(span)
                .filter { of(it) > 0 }
                .sortedByDescending(of)
                .take(TOP)
        return top.mapNotNull { work ->
            val track = tracks.find(work.trackId) ?: return@mapNotNull null
            val value = if (measured) format.duration(work.seconds) else format.count(work.days, "day")
            MostWorked(track.id, track.name, of(work) * FULL / of(top.first()), value)
        }
    }

    private fun sundays(year: Int): String? {
        val answers = checkIn.answered().filter { it.dueOn.year == year }.map { it.outcome }
        if (answers.isEmpty()) return null
        val partly = answers.count { it == Outcome.PARTLY }
        return "${answers.count { it == Outcome.DONE }} of ${answers.size} done" + if (partly > 0) ", $partly partly" else ""
    }

    private fun short(month: Month) = month.getDisplayName(TextStyle.SHORT, Locale.UK).take(3)

    private companion object {
        const val DAYS = 7
        const val HOUR = 3600
        const val LONG_DAY = 9000
        const val TOP = 5
        const val FULL = 100
    }
}
