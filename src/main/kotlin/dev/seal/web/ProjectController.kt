package dev.seal.web

import dev.seal.domain.ProjectKind
import dev.seal.service.ProjectService
import dev.seal.store.BoardStore
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.LocalDate

@Controller
@RequestMapping("/projects")
class ProjectController(
    private val service: ProjectService,
    private val store: ProjectStore,
    private val tracks: TrackStore,
    private val board: BoardStore,
    private val views: Views,
) {
    @GetMapping
    fun all(model: Model): String {
        val all = store.all()
        model.addAttribute("projects", all.map { views.project(service.standing(it)) })
        model.addAttribute("epRunning", all.any { it.active && it.kind == ProjectKind.EP })
        return "projects"
    }

    @PostMapping
    fun create(
        @RequestParam name: String,
        @RequestParam kind: ProjectKind,
        @RequestParam alias: String,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) deadline: LocalDate?,
    ): String = "redirect:/projects/${service.create(name, kind, alias, deadline)}"

    @GetMapping("/{id}")
    fun page(
        @PathVariable id: Long,
        model: Model,
    ): String {
        val view = views.project(service.standing(service.get(id)))
        val trackIds = view.tracks.map { it.track.id }.toSet()
        val pinned = board.all().filter { it.projectId == id || it.trackId in trackIds }
        model.addAttribute("view", view)
        model.addAttribute("vault", tracks.all().filter { it.projectId == null && !it.locked })
        model.addAttribute("covers", pinned.filter { it.cover })
        model.addAttribute("pinned", pinned.filterNot { it.cover })
        model.addAttribute("playable", view.tracks.mapNotNull { it.latest?.id })
        return "project"
    }

    private fun back(id: Long) = "redirect:/projects/$id"

    @PostMapping("/{id}/describe")
    fun describe(
        @PathVariable id: Long,
        @RequestParam name: String,
        @RequestParam alias: String,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) deadline: LocalDate,
    ): String {
        service.describe(id, name, alias, deadline)
        return back(id)
    }

    @PostMapping("/{id}/tracks")
    fun addTrack(
        @PathVariable id: Long,
        @RequestParam trackId: Long,
    ): String {
        service.addTrack(id, trackId)
        return back(id)
    }

    @PostMapping("/{id}/tracks/{trackId}/remove")
    fun removeTrack(
        @PathVariable id: Long,
        @PathVariable trackId: Long,
    ): String {
        service.removeTrack(id, trackId)
        return back(id)
    }

    @PostMapping("/{id}/order")
    fun reorder(
        @PathVariable id: Long,
        @RequestParam order: List<Long>,
    ): String {
        service.reorder(id, order)
        return back(id)
    }

    @PostMapping("/{id}/order-done")
    fun orderDone(
        @PathVariable id: Long,
        @RequestParam done: Boolean,
    ): String {
        service.setOrderDone(id, done)
        return back(id)
    }

    @PostMapping("/{id}/artwork-done")
    fun artworkDone(
        @PathVariable id: Long,
        @RequestParam done: Boolean,
    ): String {
        service.setArtworkDone(id, done)
        return back(id)
    }

    @PostMapping("/{id}/cover")
    fun cover(
        @PathVariable id: Long,
        @RequestParam itemId: Long,
    ): String {
        service.chooseCover(id, itemId)
        return back(id)
    }

    @PostMapping("/{id}/park")
    fun park(
        @PathVariable id: Long,
        @RequestParam parked: Boolean,
    ): String {
        service.park(id, parked)
        return back(id)
    }

    @PostMapping("/{id}/release")
    fun release(
        @PathVariable id: Long,
    ): String {
        service.release(id)
        return back(id)
    }

    @PostMapping("/{id}/delete")
    fun delete(
        @PathVariable id: Long,
    ): String {
        service.delete(id)
        return "redirect:/projects"
    }
}
