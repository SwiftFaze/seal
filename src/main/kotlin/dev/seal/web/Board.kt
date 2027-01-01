package dev.seal.web

import dev.seal.domain.DayPercent
import dev.seal.domain.Note
import dev.seal.domain.NoteKind
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.Week
import dev.seal.service.Diary
import dev.seal.service.Span
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What is left to do on one track, and what was ticked today, so a wrong tick can be taken back. */
data class Todos(
    val project: Project,
    val view: TrackView,
    val notes: List<Note>,
)

/** A running project's percentage from day to day, ready to be drawn. */
data class Run(
    val view: ProjectView,
    val from: LocalDate,
    val until: LocalDate,
    /** Days since the first one and the percentage from then on, as "0:0,6:8". */
    val points: String,
    val today: Long,
    val due: Long,
    val days: Long,
)

data class WeekView(
    val title: String,
    val figures: List<Figure>,
    /** The time in Live on each day, or none for a week before it was measured. */
    val bars: List<Column>,
    val before: LocalDate?,
    val after: LocalDate?,
)

/** What Now shows: the to-dos of everything that is running, and how it is going. */
@Component
class Board(
    private val diary: Diary,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val projects: ProjectStore,
    private val calendar: Calendar,
    private val format: Format,
    private val clock: Clock,
) {
    private fun today() = LocalDate.now(clock)

    /** The tracks in focus first, then the single, then the others in their order. */
    fun todos(running: List<ProjectView>): List<Todos> =
        running
            .flatMap { p -> p.tracks.filterNot { it.track.locked }.map { Todos(p.project, it, listed(it.track.id)) } }
            .filter { it.notes.isNotEmpty() }
            .sortedWith(compareByDescending<Todos> { it.view.inFocus }.thenByDescending { it.project.kind == ProjectKind.SINGLE })

    private fun listed(trackId: Long): List<Note> =
        notes
            .ofTrack(trackId)
            .filter { it.kind in WORK && (it.doneAt == null || it.doneAt.toLocalDate() == today()) }
            .sortedBy { it.kind != NoteKind.FIX }

    fun run(view: ProjectView): Run {
        val now = DayPercent(today(), view.percent)
        val days = projects.percents(view.project.id).filter { it.day < now.day } + now
        val from = days.first().day
        val since = { day: LocalDate -> ChronoUnit.DAYS.between(from, day) }
        val until = maxOf(view.project.deadline, now.day)
        return Run(
            view = view,
            from = from,
            until = until,
            points = days.joinToString(",") { "${since(it.day)}:${it.percent}" },
            today = since(now.day),
            due = since(view.project.deadline),
            days = since(until).coerceAtLeast(1),
        )
    }

    /** The week [day] is in, and never one to come. */
    fun week(day: LocalDate?): WeekView {
        val current = Week.start(today())
        val monday = minOf(Week.start(day ?: today()), current)
        val span = Span(monday, monday.plusDays(6))
        val since = diary.measuredSince() ?: today()
        return WeekView(
            title = title(span, current),
            figures = figures(span, since),
            bars = if (span.last >= since) bars(span) else emptyList(),
            before = monday.minusWeeks(1).takeIf { monday > minOf(diary.firstSave() ?: since, since) },
            after = monday.plusWeeks(1).takeIf { it <= current },
        )
    }

    private fun title(
        span: Span,
        current: LocalDate,
    ) = when (span.first) {
        current -> "This week"
        current.minusWeeks(1) -> "Last week"
        else -> "${format.day(span.first)} to ${format.day(span.last)}"
    }

    private fun figures(
        span: Span,
        since: LocalDate,
    ) = listOfNotNull(
        if (span.last >= since) Figure.time(seconds(span), "in Live" + before(span, since)) else null,
        Figure("${diary.daysWorked(span).size}", "of 7", "days worked"),
        Figure.count(notes.countDoneBetween(span.first, span.until), "to-do done", "to-dos done"),
        Figure.count(versions.countBetween(span.first, span.until), "export"),
    )

    private fun seconds(span: Span) = diary.secondsPerDay(span).values.sum()

    private fun before(
        span: Span,
        since: LocalDate,
    ): String {
        val last = Span(span.first.minusWeeks(1), span.last.minusWeeks(1))
        return if (last.last >= since) ", ${format.duration(seconds(last))} the week before" else ""
    }

    private fun bars(span: Span): List<Column> {
        val seconds = diary.secondsPerDay(span)
        val tips = calendar.tips(span)
        val most = seconds.values.maxOrNull() ?: 0
        return span.first
            .datesUntil(span.until)
            .toList()
            .map { day ->
                val spent = seconds[day] ?: 0
                val name = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK)
                val value = if (spent > 0) format.duration(spent) else ""
                Column(name, value, Column.height(spent, most), tips[day] ?: format.weekday(day), day == today())
            }
    }

    private companion object {
        val WORK = setOf(NoteKind.FIX, NoteKind.TODO)
    }
}
