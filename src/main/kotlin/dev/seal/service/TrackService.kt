package dev.seal.service

import dev.seal.domain.EventKind
import dev.seal.domain.NoteKind
import dev.seal.domain.Progress
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.RuleBroken
import dev.seal.domain.Stage
import dev.seal.domain.Track
import dev.seal.domain.TrackEvent
import dev.seal.domain.Version
import dev.seal.store.Export
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.time.Clock
import java.time.LocalDateTime

/** Everything that changes a track, and the rules that let one be finished. */
@Service
class TrackService(
    private val tracks: TrackStore,
    private val projects: ProjectStore,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val library: Library,
    private val clock: Clock,
) {
    private fun now() = LocalDateTime.now(clock)

    fun get(id: Long): Track = tracks.find(id) ?: throw RuleBroken("That track isn't here any more.")

    /** The track, if it can still change. */
    fun open(id: Long): Track =
        get(id).also { if (it.locked) throw RuleBroken("${it.name} is closed. Unlock it first, or keep the idea for after the release.") }

    fun projectOf(track: Track): Project? = track.projectId?.let(projects::find)

    fun kindOf(track: Track): ProjectKind = projectOf(track)?.kind ?: ProjectKind.SINGLE

    fun create(name: String): Long = tracks.insert(required(name, "Give the track a name."), now())

    fun describe(
        id: Long,
        name: String,
        alias: String,
    ) = tracks.describe(get(id).id, required(name, "Give the track a name."), alias.trim().ifEmpty { null })

    // ---- Stages

    private fun hasOpenFixes(id: Long) = notes.ofTrack(id).any { it.kind == NoteKind.FIX && !it.done }

    @Transactional
    fun setStage(
        id: Long,
        stage: Stage,
        done: Boolean,
    ) {
        val track = open(id)
        if (done && stage == Stage.POLISH && hasOpenFixes(id)) {
            throw RuleBroken("Polish is done when its fixes are. Finish the list, or take something off it.")
        }
        if (stage == Stage.ARRANGEMENT && track.sections.isNotEmpty()) {
            track.sections.forEach { tracks.setSection(id, it.id, done) }
        } else {
            tracks.setStage(id, stage, done)
        }
    }

    /**
     * Moves a track to [target] on the kanban: the stages before it are done, it and the ones after are not. Without a
     * target the track goes to the last column, which closes it.
     */
    @Transactional
    fun move(
        id: Long,
        target: Stage?,
    ) {
        val track = open(id)
        val kind = kindOf(track)
        if (target == Progress.column(track, kind)) return
        val stages = Stage.of(kind)
        val done = if (target == null) stages else stages.takeWhile { it != target }
        if (Stage.POLISH in done) checkPolished(track)
        stages.forEach { stage ->
            if (stage == target) reopenStage(track, stage) else setStage(id, stage, stage in done)
        }
        if (target == null) lock(id)
    }

    private fun checkPolished(track: Track) {
        val open = notes.ofTrack(track.id).count { it.kind == NoteKind.FIX && !it.done }
        if (open > 0) throw RuleBroken("${track.name} can't go past Polish: $open ${if (open == 1) "fix" else "fixes"} still open.")
    }

    /** Going back to the arrangement opens its last section only, so the others keep their ticks. */
    private fun reopenStage(
        track: Track,
        stage: Stage,
    ) {
        if (stage != Stage.ARRANGEMENT || track.sections.isEmpty()) {
            tracks.setStage(track.id, stage, false)
        } else if (track.sections.all { it.done }) {
            tracks.setSection(track.id, track.sections.last().id, false)
        }
    }

    fun setSection(
        id: Long,
        sectionId: Long,
        done: Boolean,
    ) = tracks.setSection(open(id).id, sectionId, done)

    @Transactional
    fun addSection(
        id: Long,
        name: String,
    ) {
        val track = open(id)
        if (track.sections.size >= MAX_SECTIONS) throw RuleBroken("$MAX_SECTIONS sections is plenty.")
        tracks.addSection(track.id, required(name, "Give the section a name."))
    }

    fun deleteSection(
        id: Long,
        sectionId: Long,
    ) = tracks.deleteSection(open(id).id, sectionId)

    // ---- Focus and closing

    @Transactional
    fun focus(
        id: Long,
        on: Boolean,
    ) {
        val track = open(id)
        val project = projectOf(track)
        if (!on) return tracks.focus(id, null)
        if (project?.kind != ProjectKind.EP || !project.active) throw RuleBroken("Only tracks of the EP you're working on can be in focus.")
        val others = tracks.ofProject(project.id).filter { it.focused && it.id != id }
        if (others.size >= MAX_FOCUS) {
            throw RuleBroken("${others.joinToString(" and ") { it.name }} are in focus. Close one of them, or take it out, first.")
        }
        if (!track.focused) tracks.focus(id, now())
    }

    @Transactional
    fun lock(id: Long) {
        val track = open(id)
        val project = projectOf(track)
        if (project?.kind == ProjectKind.SINGLE) throw RuleBroken("A single closes when you release it.")
        val left = project?.let { Progress.current(track, it.kind) }
        if (left != null) throw RuleBroken("${left.label} is still open on ${track.name}.")
        close(track)
    }

    fun close(track: Track) {
        val at = now()
        notes.shelveOpenTodos(track.id)
        tracks.lock(track.id, at)
        tracks.focus(track.id, null)
        tracks.addEvent(TrackEvent(track.id, EventKind.LOCKED, at, null))
    }

    @Transactional
    fun unlock(
        id: Long,
        reason: String,
    ) {
        val track = get(id)
        if (!track.locked) return
        if (projectOf(track)?.releasedAt != null) throw RuleBroken("${track.name} is released. Keep the idea for a next version.")
        val why = required(reason, "Say why you're reopening it. That's the whole point of the lock.")
        tracks.lock(id, null)
        tracks.addEvent(TrackEvent(id, EventKind.UNLOCKED, now(), why))
    }

    // ---- Versions and folders

    @Transactional
    fun assign(
        versionId: Long,
        trackId: Long,
    ) = versions.assign(versionId, get(trackId).id)

    /** Not transactional: the copy can be hundreds of megabytes, and the database has one connection. */
    fun upload(
        id: Long,
        file: MultipartFile,
    ) {
        val track = get(id)
        if (file.isEmpty) throw RuleBroken("Choose a WAV file first.")
        val at = now().withNano(0)
        val stored = library.keepWav(file, at)
        val name = file.originalFilename?.substringAfterLast('/')?.substringAfterLast('\\') ?: "upload.wav"
        val version = Version(0, track.id, name, at, stored.path, stored.shape.seconds, stored.shape.peaks)
        versions.insert(Export("upload:$name", name, file.size, at), version)
    }

    @Transactional
    fun merge(
        from: Long,
        into: Long,
    ) {
        if (from == into) throw RuleBroken("Choose another track to merge into.")
        val gone = open(from)
        if (gone.projectId != null) throw RuleBroken("Take ${gone.name} out of its project before merging it.")
        tracks.merge(from, get(into).id)
    }

    companion object {
        const val MAX_FOCUS = 2
        private const val MAX_SECTIONS = 12
    }
}

internal fun required(
    text: String,
    complaint: String,
): String = text.trim().ifEmpty { throw RuleBroken(complaint) }
