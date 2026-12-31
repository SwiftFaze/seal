package dev.seal.web

import dev.seal.domain.Note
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
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.servlet.mvc.support.RedirectAttributes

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
        val shown = all.firstOrNull { it.id == version } ?: all.firstOrNull()
        val project = service.projectOf(track)
        model.addAttribute("view", views.track(track, service.kindOf(track)))
        model.addAttribute("project", project)
        model.addAttribute("number", project?.let { tracks.ofProject(it.id).indexOfFirst { member -> member.id == id } + 1 })
        model.addAttribute("versions", all)
        model.addAttribute("shown", shown)
        model.addAttribute("wave", shown?.let { views.wave(track, it) })
        model.addAttribute("events", tracks.events(id))
        model.addAttribute("pinned", board.all().filter { it.trackId == id })
        model.addAttribute("others", tracks.all().filter { it.id != id })
        model.addAttribute("openProjects", projects.active().map { it.project })
        model.addAttribute("days", views.lastDays(tracks.sessionDays(id)))
        addNotes(model, id)
        return "track"
    }

    private fun addNotes(
        model: Model,
        id: Long,
    ) {
        val written = notes.ofTrack(id)
        model.addAttribute("fixes", written.filter { it.kind == NoteKind.FIX })
        model.addAttribute("todos", written.filter { it.kind == NoteKind.TODO }.sortedWith(IN_SONG_ORDER))
        model.addAttribute("plain", written.filter { it.kind == NoteKind.NOTE })
        model.addAttribute("later", written.filter { it.kind == NoteKind.AFTER_RELEASE })
        model.addAttribute("maxFixes", NoteService.MAX_FIXES)
    }

    @PostMapping("/{id}/describe")
    fun describe(
        @PathVariable id: Long,
        @RequestParam name: String,
        @RequestParam alias: String,
        request: HttpServletRequest,
    ): String {
        service.describe(id, name, alias)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/stage")
    fun stage(
        @PathVariable id: Long,
        @RequestParam stage: Stage,
        @RequestParam done: Boolean,
        request: HttpServletRequest,
    ): String {
        service.setStage(id, stage, done)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/sections")
    fun addSection(
        @PathVariable id: Long,
        @RequestParam name: String,
        request: HttpServletRequest,
    ): String {
        service.addSection(id, name)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/sections/times")
    fun sectionTimes(
        @PathVariable id: Long,
        @RequestParam starts: List<Double>,
        request: HttpServletRequest,
    ): String {
        service.setSectionStarts(id, starts)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/sections/{sectionId}")
    fun section(
        @PathVariable id: Long,
        @PathVariable sectionId: Long,
        @RequestParam done: Boolean,
        request: HttpServletRequest,
    ): String {
        service.setSection(id, sectionId, done)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/sections/{sectionId}/delete")
    fun deleteSection(
        @PathVariable id: Long,
        @PathVariable sectionId: Long,
        request: HttpServletRequest,
    ): String {
        service.deleteSection(id, sectionId)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/focus")
    fun focus(
        @PathVariable id: Long,
        @RequestParam on: Boolean,
        request: HttpServletRequest,
    ): String {
        service.focus(id, on)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/project")
    fun addToProject(
        @PathVariable id: Long,
        @RequestParam projectId: Long,
        request: HttpServletRequest,
    ): String {
        projects.addTrack(projectId, id)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/upload")
    fun upload(
        @PathVariable id: Long,
        @RequestParam file: MultipartFile,
        request: HttpServletRequest,
    ): String {
        service.upload(id, file)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{id}/merge")
    fun merge(
        @PathVariable id: Long,
        @RequestParam into: Long,
    ): String {
        service.merge(id, into)
        return "redirect:/tracks/$into"
    }

    @PostMapping("/{id}/versions/{versionId}/unassign")
    fun unassign(
        @PathVariable id: Long,
        @PathVariable versionId: Long,
        request: HttpServletRequest,
    ): String {
        versions.unassign(versionId)
        return request.back("/tracks/$id")
    }

    private companion object {
        /** Open ones first, then by their moment; the ones about the whole track last. */
        val IN_SONG_ORDER = compareBy<Note>({ it.done }, { it.atSeconds ?: Double.MAX_VALUE }, { it.id })
    }
}

/** Closing a track, and what can happen to a closed one. */
@Controller
@RequestMapping("/tracks/{id}")
class ClosingController(
    private val service: TrackService,
    private val notes: NoteService,
) {
    @PostMapping("/lock")
    fun lock(
        @PathVariable id: Long,
        request: HttpServletRequest,
        redirect: RedirectAttributes,
    ): String {
        service.lock(id)
        redirect.addFlashAttribute("said", "${service.get(id).name} is closed. It counts as released.")
        return request.back("/tracks/$id")
    }

    @PostMapping("/unlock")
    fun unlock(
        @PathVariable id: Long,
        @RequestParam reason: String,
    ): String {
        service.unlock(id, reason)
        return "redirect:/tracks/$id"
    }

    /** The answer to a closed track that was saved again; an idea written with it is kept for later. */
    @PostMapping("/leave-closed")
    fun leaveClosed(
        @PathVariable id: Long,
        @RequestParam(required = false) idea: String?,
        request: HttpServletRequest,
        redirect: RedirectAttributes,
    ): String {
        if (idea != null) notes.add(id, NoteKind.AFTER_RELEASE, idea)
        service.leaveClosed(id)
        redirect.addFlashAttribute("said", if (idea == null) "Good. It stays closed." else "Kept under After release.")
        return request.back("/tracks/$id")
    }
}

@Controller
@RequestMapping("/tracks/{id}/notes")
class NoteController(
    private val service: NoteService,
) {
    @PostMapping
    fun add(
        @PathVariable id: Long,
        @RequestParam kind: NoteKind,
        @RequestParam body: String,
        @RequestParam(required = false) versionId: Long?,
        @RequestParam(required = false) seconds: Double?,
        request: HttpServletRequest,
    ): String {
        service.add(id, kind, body, Moment(versionId, seconds))
        return request.back("/tracks/$id")
    }

    @PostMapping("/{noteId}/done")
    fun done(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
        @RequestParam done: Boolean,
        request: HttpServletRequest,
    ): String {
        service.setDone(id, noteId, done)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{noteId}/kind")
    fun kind(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
        @RequestParam kind: NoteKind,
        request: HttpServletRequest,
    ): String {
        service.setKind(id, noteId, kind)
        return request.back("/tracks/$id")
    }

    @PostMapping("/{noteId}/delete")
    fun delete(
        @PathVariable id: Long,
        @PathVariable noteId: Long,
        request: HttpServletRequest,
    ): String {
        service.delete(id, noteId)
        return request.back("/tracks/$id")
    }
}
