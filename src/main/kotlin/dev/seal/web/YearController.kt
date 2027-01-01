package dev.seal.web

import dev.seal.domain.Outcome
import dev.seal.domain.Project
import dev.seal.service.CheckInService
import dev.seal.service.Diary
import dev.seal.service.Span
import dev.seal.store.ProjectStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.time.LocalDate

@Controller
class YearController(
    private val diary: Diary,
    private val versions: VersionStore,
    private val projects: ProjectStore,
    private val checkIn: CheckInService,
    private val calendar: Calendar,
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
        model.addAttribute("lead", calendar.lead(span))
        model.addAttribute("weeks", calendar.weeks(span))
        model.addAttribute("days", calendar.days(span, measured))
        model.addAttribute("months", calendar.monthNames(span))
        model.addAttribute("bars", calendar.months(span, measured))
        model.addAttribute("most", calendar.most(span, measured))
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

    private fun sundays(year: Int): String? {
        val answers = checkIn.answered().filter { it.dueOn.year == year }.map { it.outcome }
        if (answers.isEmpty()) return null
        val partly = answers.count { it == Outcome.PARTLY }
        return "${answers.count { it == Outcome.DONE }} of ${answers.size} done" + if (partly > 0) ", $partly partly" else ""
    }
}
