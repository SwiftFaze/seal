package dev.seal.web

import dev.seal.domain.NoteKind
import dev.seal.domain.Stage
import dev.seal.service.Moment
import dev.seal.service.NoteService
import dev.seal.service.ProjectService
import dev.seal.service.TrackService
import dev.seal.store.BoardStore
import dev.seal.store.NoteStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartFile

@Controller
@RequestMapping("/tracks")
class TrackController(
    private val service: TrackService,
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val board: BoardStore,
    private val projects: ProjectService,
    private val views: Views,
) {
    @GetMapping
    fun all(model: Model): String {
        val all = tracks.all()
        val names = all.mapNotNull { it.projectId }.distinct().associateWith { projects.get(it) }
        model.addAttribute("vault", all.filter { it.projectId == null }.map { views.track(it, service.kindOf(it)) })
        model.addAttribute("placed", all.filter { it.projectId != null }.map { views.track(it, service.kindOf(it)) })
        model.addAttribute("projects", names)
        return "tracks"
    }

    @PostMapping
    fun create(
        @RequestParam name: String,
    ): String = "redirect:/tracks/${service.create(name)}"

    @GetMapping("/{id}")
    fun page(
        @PathVariable id: Long,
        @RequestParam(required = false) version: Long?,
        model: Model,
    ): String {
        val track = service.get(id)
        val all = versions.ofTrack(id)
        val written = notes.ofTrack(id)
        val shown = all.firstOrNull { it.id == version } ?: all.firstOrNull()
        model.addAttribute("view", views.track(track, service.kindOf(track)))
        model.addAttribute("project", service.projectOf(track))
        model.addAttribute("versions", all)
        model.addAttribute("shown", shown)
        model.addAttribute("pins", views.pins(written, shown))
        model.addAttribute("versionNames", all.associate { it.id to it.fileName })
        model.addAttribute("fixes", written.filter { it.kind == NoteKind.FIX })
        model.addAttribute("todos", written.filter { it.kind == NoteKind.TODO }.sortedBy { it.done })
        model.addAttribute("plain", written.filter { it.kind == NoteKind.NOTE })
        model.addAttribute("later", written.filter { it.kind == NoteKind.AFTER_RELEASE })
        model.addAttribute("sessions", tracks.sessionDays(id))
        model.addAttribute("events", tracks.events(id))
        model.addAttribute("pinned", board.all().filter { it.trackId == id })
        model.addAttribute("others", tracks.all().filter { it.id != id })
        model.addAttribute("openProjects", projects.active().map { it.project })
        model.addAttribute("sectionsDone", track.sections.count { it.done })
        model.addAttribute("maxFixes", NoteService.MAX_FIXES)
        return "track"
    }

    private fun back(id: Long) = "redirect:/tracks/$id"

    @PostMapping("/{id}/describe")
    fun describe(
        @PathVariable id: Long,
        @RequestParam name: String,
        @RequestParam alias: String,
    ): String {
        service.describe(id, name, alias)
        return back(id)
    }

    @PostMapping("/{id}/stage")
    fun stage(
        @PathVariable id: Long,
        @RequestParam stage: Stage,
        @RequestParam done: Boolean,
    ): String {
        service.setStage(id, stage, done)
        return back(id)
    }

    /** A card dropped on a kanban column; no stage means the closed column. */
    @PostMapping("/{id}/move")
    fun move(
        @PathVariable id: Long,
        @RequestParam(required = false) stage: Stage?,
    ): String {
        service.move(id, stage)
        return service.get(id).projectId?.let { "redirect:/projects/$it" } ?: back(id)
    }

    @PostMapping("/{id}/sections")
    fun addSection(
        @PathVariable id: Long,
        @RequestParam name: String,
    ): String {
        service.addSection(id, name)
        return back(id)
    }

    @PostMapping("/{id}/sections/{sectionId}")
    fun section(
        @PathVariable id: Long,
        @PathVariable sectionId: Long,
        @RequestParam done: Boolean,
    ): String {
        service.setSection(id, sectionId, done)
        return back(id)
    }

    @PostMapping("/{id}/sections/{sectionId}/delete")
    fun deleteSection(
        @PathVariable id: Long,
        @PathVariable sectionId: Long,
    ): String {
        service.deleteSection(id, sectionId)
        return back(id)
    }

    @PostMapping("/{id}/focus")
    fun focus(
        @PathVariable id: Long,
        @RequestParam on: Boolean,
    ): String {
        service.focus(id, on)
        return back(id)
    }

    @PostMapping("/{id}/lock")
    fun lock(
        @PathVariable id: Long,
    ): String {
        service.lock(id)
        return back(id)
    }

    @PostMapping("/{id}/unlock")
    fun unlock(
        @PathVariable id: Long,
        @RequestParam reason: String,
    ): String {
        service.unlock(id, reason)
        return back(id)
    }

    @PostMapping("/{id}/project")
    fun addToProject(
        @PathVariable id: Long,
        @RequestParam projectId: Long,
    ): String {
        projects.addTrack(projectId, id)
        return back(id)
    }

    @PostMapping("/{id}/upload")
    fun upload(
        @PathVariable id: Long,
        @RequestParam file: MultipartFile,
    ): String {
        service.upload(id, file)
        return back(id)
    }

    @PostMapping("/{id}/merge")
    fun merge(
        @PathVariable id: Long,
        @RequestParam into: Long,
    ): String {
        service.merge(id, into)
        return back(into)
    }

    @PostMapping("/{id}/versions/{versionId}/unassign")
    fun unassign(
        @PathVariable id: Long,
        @PathVariable versionId: Long,
    ): String {
        versions.unassign(versionId)
        return back(id)
    }
}

@Controller
@RequestMapping("/tracks/{id}/notes")
class NoteController(
    private val service: NoteService,
) {
    private fun back(
        id: Long,
        versionId: Long?,
    ) = "redirect:/tracks/$id" + (versionId?.let { "?version=$it" } ?: "")

    @PostMapping
    fun add(
        @PathVariable id: Long,
        @RequestParam kind: NoteKind,
        @RequestParam body: String,
        @RequestParam(required = false) versionId: Long?,
        @RequestParam(required = false) seconds: Double?,
    ): String {
        service.add(id, kind, body, Moment(versionId, seconds))
        return back(id, versionId)
    }

    @PostMapping("/{noteId}/done")
    fun done(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
        @RequestParam done: Boolean,
    ): String {
        service.setDone(id, noteId, done)
        return back(id, null)
    }

    @PostMapping("/{noteId}/kind")
    fun kind(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
        @RequestParam kind: NoteKind,
    ): String {
        service.setKind(id, noteId, kind)
        return back(id, null)
    }

    @PostMapping("/{noteId}/delete")
    fun delete(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
    ): String {
        service.delete(id, noteId)
        return back(id, null)
    }
}
