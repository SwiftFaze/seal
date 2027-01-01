package dev.seal.service

import dev.seal.domain.DayPercent
import dev.seal.domain.Pace
import dev.seal.domain.Progress
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.RuleBroken
import dev.seal.domain.Stage
import dev.seal.domain.Track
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

/** One line of an edited track list: a track, or only the name of a new one. */
data class Member(
    val trackId: Long?,
    val name: String,
    val focused: Boolean,
)

/** A project as it was edited. Without [members] its tracks stay as they are. */
data class Description(
    val name: String,
    val alias: String,
    val deadline: LocalDate?,
    val members: List<Member>? = null,
)

@Service
class ProjectService(
    private val projects: ProjectStore,
    private val tracks: TrackStore,
    private val sections: SectionStore,
    private val trackService: TrackService,
    private val clock: Clock,
) {
    private fun today() = LocalDate.now(clock)

    fun get(id: Long): Project = projects.find(id) ?: throw RuleBroken("That project isn't here any more.")

    private fun unreleased(id: Long): Project = get(id).also { if (it.releasedAt != null) throw RuleBroken("${it.name} is released.") }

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

    @Transactional
    fun describe(
        id: Long,
        to: Description,
    ) {
        val project = unreleased(id)
        // A date that has slipped may stay, so an overdue project can still be renamed.
        val due = to.deadline ?: project.deadline
        if (due != project.deadline) checkToCome(due)
        val title = required(to.name, "Give the project a name.")
        projects.update(project.copy(name = title, alias = to.alias.trim().ifEmpty { null }, deadline = due))
        to.members?.let { arrange(project, it) }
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

    /** Makes the track list what it was edited to: who is on it, in which order, and who is in focus. */
    private fun arrange(
        project: Project,
        wanted: List<Member>,
    ) {
        val before = tracks.ofProject(project.id).map { it.id }
        val kept = wanted.mapNotNull { it.trackId }
        if (kept.size != kept.toSet().size) throw RuleBroken("A track is on the list twice.")
        (before - kept.toSet()).forEach {
            tracks.place(it, null, 0)
            tracks.focus(it, null)
        }
        val ids = wanted.map { it.trackId ?: trackService.create(required(it.name, "Give the new track a name.")) }
        (ids - before.toSet()).forEach { addTrack(project.id, it) }
        ids.forEachIndexed { index, id -> tracks.place(id, project.id, index + 1) }
        if (project.kind == ProjectKind.EP && project.active) setFocus(project, ids.filterIndexed { index, _ -> wanted[index].focused })
    }

    /** First out, then in, so two tracks can change places without being one too many. */
    private fun setFocus(
        project: Project,
        wanted: List<Long>,
    ) {
        val (into, out) = tracks.ofProject(project.id).filter { !it.locked }.partition { it.id in wanted }
        if (into.size > TrackService.MAX_FOCUS) throw RuleBroken("Only ${TrackService.MAX_FOCUS} tracks can be in focus.")
        out.forEach { trackService.focus(it.id, false) }
        into.forEach { trackService.focus(it.id, true) }
    }

    fun setOrderDone(
        id: Long,
        done: Boolean,
    ) = projects.update(unreleased(id).copy(orderDone = done))

    fun setArtworkDone(
        id: Long,
        done: Boolean,
    ) = projects.update(unreleased(id).copy(artworkDone = done))

    fun setCover(
        id: Long,
        coverId: Long,
    ) = projects.update(unreleased(id).copy(coverId = coverId))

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
