package dev.seal.service

import dev.seal.domain.BoardKind
import dev.seal.domain.DayPercent
import dev.seal.domain.Pace
import dev.seal.domain.Progress
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.RuleBroken
import dev.seal.domain.Stage
import dev.seal.domain.Track
import dev.seal.store.BoardStore
import dev.seal.store.ProjectStore
import dev.seal.store.SectionStore
import dev.seal.store.TrackStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** A project with its tracks in order and where it stands today. */
data class Standing(
    val project: Project,
    val tracks: List<Track>,
    val percent: Int,
    val pace: Pace,
)

/** What a new project starts from. */
data class Plan(
    val name: String,
    val kind: ProjectKind,
    val alias: String = "",
    val deadline: LocalDate? = null,
    val firstTrackId: Long? = null,
)

@Service
class ProjectService(
    private val projects: ProjectStore,
    private val tracks: TrackStore,
    private val sections: SectionStore,
    private val board: BoardStore,
    private val trackService: TrackService,
    private val clock: Clock,
) {
    private fun today() = LocalDate.now(clock)

    fun get(id: Long): Project = projects.find(id) ?: throw RuleBroken("That project isn't here any more.")

    private fun unreleased(id: Long): Project =
        get(id).also { if (it.releasedAt != null) throw RuleBroken("${it.name} is released. It's done.") }

    fun standing(project: Project): Standing {
        val members = tracks.ofProject(project.id)
        val today = DayPercent(today(), Progress.ofProject(project, members))
        val first = projects.firstPercent(project.id) ?: today
        return Standing(project, members, today.percent, Pace.of(first, today, project.deadline))
    }

    fun active(): List<Standing> = projects.all().filter { it.active }.map(::standing)

    /** Notes today's percentage of everything in progress; the pace is measured from these. */
    fun logProgress() = active().forEach { projects.logPercent(it.project.id, DayPercent(today(), it.percent)) }

    @Transactional
    fun create(plan: Plan): Long {
        makeRoom(plan.kind)
        val due = plan.deadline ?: usualDate(plan.kind)
        checkToCome(due)
        val title = required(plan.name, "Give the project a name.")
        val alias = plan.alias.trim().ifEmpty { null }
        val id = projects.insert(Project(0, title, plan.kind, alias, today(), due, false, false, null, false, null))
        plan.firstTrackId?.let { addTrack(id, it) }
        return id
    }

    private fun usualDate(kind: ProjectKind) = today().plusMonths(if (kind == ProjectKind.SINGLE) SINGLE_MONTHS else EP_MONTHS)

    private fun makeRoom(kind: ProjectKind) {
        val current = projects.all().firstOrNull { it.active && it.kind == kind } ?: return
        throw RuleBroken("You're already working on ${current.name}. Release it or park it before starting another ${kind.label}.")
    }

    fun describe(
        id: Long,
        name: String,
        alias: String,
        deadline: LocalDate?,
    ) {
        val project = unreleased(id)
        // A date that has slipped may stay, so an overdue project can still be renamed.
        val due = deadline ?: project.deadline
        if (due != project.deadline) checkToCome(due)
        val title = required(name, "Give the project a name.")
        projects.update(project.copy(name = title, alias = alias.trim().ifEmpty { null }, deadline = due))
    }

    private fun checkToCome(date: LocalDate) {
        if (!date.isAfter(today())) throw RuleBroken("Pick a release date that's still to come.")
    }

    @Transactional
    fun addTrack(
        id: Long,
        trackId: Long,
    ) {
        val project = unreleased(id)
        val track = trackService.get(trackId)
        if (track.projectId != null) throw RuleBroken("${track.name} is already part of a project.")
        val members = tracks.ofProject(id)
        if (project.kind == ProjectKind.SINGLE && members.isNotEmpty()) throw RuleBroken("A single is one track.")
        tracks.place(trackId, id, (members.maxOfOrNull { it.position } ?: 0) + 1)
        if (project.kind == ProjectKind.SINGLE && !track.locked) tracks.focus(trackId, LocalDateTime.now(clock))
        fillIn(track, project)
    }

    /** For a track that has no Ableton project here yet. */
    @Transactional
    fun addNewTrack(
        id: Long,
        name: String,
    ) = addTrack(id, trackService.create(required(name, "Pick a track, or give the new one a name.")))

    /** What a track takes from the project it joins, unless it already has its own. */
    private fun fillIn(
        track: Track,
        project: Project,
    ) {
        if (track.alias == null && project.alias != null) tracks.describe(track.id, track.name, project.alias)
        if (track.sections.isEmpty() && Stage.ARRANGEMENT !in track.stages) {
            Progress.DEFAULT_SECTIONS.forEach { sections.add(track.id, it) }
        }
    }

    @Transactional
    fun removeTrack(
        id: Long,
        trackId: Long,
    ) {
        unreleased(id)
        if (trackService.get(trackId).projectId != id) return
        tracks.place(trackId, null, 0)
        tracks.focus(trackId, null)
    }

    @Transactional
    fun reorder(
        id: Long,
        order: List<Long>,
    ) {
        unreleased(id)
        val members = tracks.ofProject(id).map { it.id }
        if (order.toSet() != members.toSet() || order.size != members.size) throw RuleBroken("The track list changed. Reload the page.")
        order.forEachIndexed { index, trackId -> tracks.place(trackId, id, index + 1) }
    }

    fun setOrderDone(
        id: Long,
        done: Boolean,
    ) = projects.update(unreleased(id).copy(orderDone = done))

    fun setArtworkDone(
        id: Long,
        done: Boolean,
    ) = projects.update(unreleased(id).copy(artworkDone = done))

    @Transactional
    fun chooseCover(
        id: Long,
        itemId: Long,
    ) {
        val item = board.find(itemId)?.takeIf { it.kind == BoardKind.IMAGE } ?: throw RuleBroken("Choose an image from the board.")
        projects.update(unreleased(id).copy(coverItemId = item.id))
    }

    @Transactional
    fun park(
        id: Long,
        parked: Boolean,
    ) {
        val project = unreleased(id)
        if (project.parked == parked) return
        if (!parked) makeRoom(project.kind)
        // A date that passed while nobody was looking is no date to work towards.
        val due = if (!parked && !project.deadline.isAfter(today())) usualDate(project.kind) else project.deadline
        projects.update(project.copy(parked = parked, deadline = due))
        if (parked) tracks.ofProject(id).forEach { tracks.focus(it.id, null) }
    }

    @Transactional
    fun release(id: Long) {
        val project = unreleased(id)
        val members = tracks.ofProject(id)
        if (members.isEmpty()) throw RuleBroken("There's nothing on ${project.name} yet.")
        if (project.kind == ProjectKind.SINGLE) closeSingle(members.single()) else checkEp(project, members)
        projects.update(project.copy(releasedAt = LocalDateTime.now(clock), parked = false))
    }

    private fun closeSingle(track: Track) {
        if (track.locked) return
        Progress.current(track, ProjectKind.SINGLE)?.let { throw RuleBroken("${it.label} is still open on ${track.name}.") }
        trackService.close(track)
    }

    private fun checkEp(
        project: Project,
        members: List<Track>,
    ) {
        val open = members.filterNot { it.locked }
        if (open.isNotEmpty()) throw RuleBroken("Still open: ${open.joinToString { it.name }}.")
        if (!project.orderDone) throw RuleBroken("Settle the track order first.")
        if (!project.artworkDone) throw RuleBroken("Finish the artwork first.")
    }

    /** Deletes the plan, not the music: its tracks go back to the vault. */
    @Transactional
    fun delete(id: Long) {
        unreleased(id)
        tracks.ofProject(id).forEach {
            tracks.place(it.id, null, 0)
            tracks.focus(it.id, null)
        }
        projects.delete(id)
    }

    private companion object {
        const val SINGLE_MONTHS = 2L
        const val EP_MONTHS = 3L
    }
}
