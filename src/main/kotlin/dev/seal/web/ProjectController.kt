package dev.seal.web

import dev.seal.domain.NoteKind
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.RuleBroken
import dev.seal.service.BoardService
import dev.seal.service.Plan
import dev.seal.service.ProjectService
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import jakarta.servlet.http.HttpServletRequest
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The pages about projects. The running EP has no page of its own: it lives on Now. */
@Controller
@RequestMapping("/projects")
class ProjectPages(
    private val service: ProjectService,
    private val store: ProjectStore,
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val views: Views,
    private val shelves: Shelves,
) {
    @GetMapping
    fun all(model: Model): String {
        val all = store.all().map { views.project(service.standing(it)) }
        model.addAttribute("running", all.filter { it.project.active }.sortedBy { it.project.kind })
        model.addAttribute("parked", all.filter { it.project.parked })
        model.addAttribute("released", all.filter { it.project.releasedAt != null })
        model.addAttribute("vault", shelves.vault())
        return "projects"
    }

    @GetMapping("/{id}")
    fun page(
        @PathVariable id: Long,
        model: Model,
    ): String {
        val project = service.get(id)
        if (project.active && project.kind == ProjectKind.EP) return "redirect:/"
        val view = views.project(service.standing(project))
        model.addAttribute("view", view)
        model.addAttribute("vault", shelves.vault())
        model.addAttribute("pinned", shelves.pinned(view))
        model.addAttribute("covers", shelves.covers(view))
        model.addAttribute("ideas", view.tracks.flatMap { notes.ofTrack(it.track.id) }.filter { it.kind == NoteKind.AFTER_RELEASE })
        model.addAttribute("exports", view.tracks.sumOf { versions.ofTrack(it.track.id).size })
        model.addAttribute("daysTaken", daysTaken(project, view))
        return "project"
    }

    /** From the first save of any of its tracks to the release. */
    private fun daysTaken(
        project: Project,
        view: ProjectView,
    ): Long? {
        val out = project.releasedAt?.toLocalDate() ?: return null
        val first = view.tracks.mapNotNull { tracks.sessionDays(it.track.id).lastOrNull() }.minOrNull() ?: project.startedOn
        return ChronoUnit.DAYS.between(first, out).takeIf { it >= 0 }
    }
}

@Controller
@RequestMapping("/projects")
class ProjectController(
    private val service: ProjectService,
    private val board: BoardService,
) {
    @PostMapping
    fun create(
        @RequestParam name: String,
        @RequestParam kind: ProjectKind,
        @RequestParam(defaultValue = "") alias: String,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) deadline: LocalDate?,
        @RequestParam(required = false) trackId: Long?,
        redirect: RedirectAttributes,
    ): String {
        val id = service.create(Plan(name, kind, alias, deadline, trackId))
        redirect.addFlashAttribute("said", "${service.get(id).name} is running.")
        return "redirect:/"
    }

    @PostMapping("/{id}/describe")
    fun describe(
        @PathVariable id: Long,
        @RequestParam name: String,
        @RequestParam alias: String,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) deadline: LocalDate?,
        @RequestParam(required = false) file: MultipartFile?,
        request: HttpServletRequest,
    ): String {
        service.describe(id, name, alias, deadline)
        if (file != null && !file.isEmpty) service.chooseCover(id, board.addCover(file, id))
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/tracks")
    fun addTrack(
        @PathVariable id: Long,
        @RequestParam(required = false) trackId: Long?,
        @RequestParam(defaultValue = "") name: String,
        request: HttpServletRequest,
    ): String {
        if (trackId != null) service.addTrack(id, trackId) else service.addNewTrack(id, name)
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/tracks/{trackId}/remove")
    fun removeTrack(
        @PathVariable id: Long,
        @PathVariable trackId: Long,
        request: HttpServletRequest,
    ): String {
        service.removeTrack(id, trackId)
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/order")
    fun reorder(
        @PathVariable id: Long,
        @RequestParam order: List<Long>,
        request: HttpServletRequest,
    ): String {
        service.reorder(id, order)
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/order-done")
    fun orderDone(
        @PathVariable id: Long,
        @RequestParam done: Boolean,
        request: HttpServletRequest,
    ): String {
        service.setOrderDone(id, done)
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/artwork-done")
    fun artworkDone(
        @PathVariable id: Long,
        @RequestParam done: Boolean,
        request: HttpServletRequest,
    ): String {
        service.setArtworkDone(id, done)
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/cover")
    fun cover(
        @PathVariable id: Long,
        @RequestParam itemId: Long,
        request: HttpServletRequest,
    ): String {
        service.chooseCover(id, itemId)
        return request.back("/projects/$id")
    }

    /** A cover straight from a file; it lands on the board as well. */
    @PostMapping("/{id}/cover-file")
    fun coverFile(
        @PathVariable id: Long,
        @RequestParam file: MultipartFile,
        request: HttpServletRequest,
    ): String {
        if (service.get(id).releasedAt != null) throw RuleBroken("It's released. Its cover stays as it is.")
        service.chooseCover(id, board.addCover(file, id))
        return request.back("/projects/$id")
    }

    @PostMapping("/{id}/park")
    fun park(
        @PathVariable id: Long,
        @RequestParam parked: Boolean,
        redirect: RedirectAttributes,
    ): String {
        service.park(id, parked)
        redirect.addFlashAttribute("said", "${service.get(id).name} is ${if (parked) "parked" else "running again"}.")
        return if (parked) "redirect:/projects" else "redirect:/"
    }

    @PostMapping("/{id}/release")
    fun release(
        @PathVariable id: Long,
        redirect: RedirectAttributes,
    ): String {
        service.release(id)
        redirect.addFlashAttribute("said", "${service.get(id).name} is out.")
        return "redirect:/projects/$id"
    }

    @PostMapping("/{id}/delete")
    fun delete(
        @PathVariable id: Long,
    ): String {
        service.delete(id)
        return "redirect:/projects"
    }
}
