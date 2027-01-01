package dev.seal.web

import dev.seal.domain.DayPercent
import dev.seal.domain.Note
import dev.seal.domain.NoteKind
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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

data class Figures(
    val daysWorked: Int,
    val todosDone: Int,
    val exports: Int,
)

/** What Now shows: the to-dos of everything that is running, and how it is going. */
@Component
class Board(
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val projects: ProjectStore,
    private val views: Views,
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

    fun figures(): Figures {
        val week = today().minusDays(WEEK - 1).atStartOfDay()
        return Figures(
            daysWorked = tracks.sessionDaysSince(week, null),
            todosDone = notes.countDoneSince(week),
            exports = versions.countSince(today().minusDays(MONTH - 1).atStartOfDay(), null),
        )
    }

    fun daysWorked(): List<Boolean> = views.lastDays(tracks.sessionDays())

    private companion object {
        const val WEEK = 7L
        const val MONTH = 30L
        val WORK = setOf(NoteKind.FIX, NoteKind.TODO)
    }
}
