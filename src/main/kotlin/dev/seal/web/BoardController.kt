package dev.seal.web

import dev.seal.domain.BoardItem
import dev.seal.domain.BoardRules
import dev.seal.service.BoardService
import dev.seal.service.Pin
import dev.seal.service.ProjectService
import dev.seal.store.BoardStore
import dev.seal.store.TrackStore
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartFile

data class Pinned(
    val item: BoardItem,
    val embed: String?,
    /** "track-3", "project-1" or empty: the value of its pin menu. */
    val pin: String,
    /** The name of what it is pinned to. */
    val pinnedTo: String?,
)

@Controller
@RequestMapping("/board")
class BoardController(
    private val service: BoardService,
    private val board: BoardStore,
    private val tracks: TrackStore,
    private val projects: ProjectService,
) {
    @GetMapping
    fun page(model: Model): String {
        model.addAttribute("items", board.all().map { Pinned(it, it.url?.let(BoardRules::embed), pinText(it), nameOfPin(it)) })
        model.addAttribute("tracks", tracks.all())
        model.addAttribute("openProjects", projects.active().map { it.project })
        return "board"
    }

    private fun pinText(item: BoardItem) =
        when {
            item.trackId != null -> "track-${item.trackId}"
            item.projectId != null -> "project-${item.projectId}"
            else -> ""
        }

    private fun nameOfPin(item: BoardItem) = item.trackId?.let(tracks::find)?.name ?: item.projectId?.let { projects.get(it).name }

    private fun pin(text: String): Pin {
        val id = text.substringAfter('-', "").toLongOrNull()
        return when (text.substringBefore('-')) {
            "track" -> Pin(trackId = id)
            "project" -> Pin(projectId = id)
            else -> Pin()
        }
    }

    @PostMapping("/links")
    fun link(
        @RequestParam url: String,
        @RequestParam(defaultValue = "") title: String,
        @RequestParam(defaultValue = "") pin: String,
    ): String {
        service.addLink(url, title, pin(pin))
        return "redirect:/board"
    }

    @PostMapping("/files")
    fun file(
        @RequestParam file: MultipartFile,
        @RequestParam(defaultValue = "") title: String,
        @RequestParam(defaultValue = "") pin: String,
    ): String {
        service.addFile(file, title, pin(pin))
        return "redirect:/board"
    }

    @PostMapping("/{id}/pin")
    fun repin(
        @PathVariable id: Long,
        @RequestParam(defaultValue = "") pin: String,
        @RequestParam(defaultValue = "false") cover: Boolean,
    ): String {
        service.pin(id, pin(pin), cover)
        return "redirect:/board"
    }

    @PostMapping("/{id}/delete")
    fun delete(
        @PathVariable id: Long,
    ): String {
        service.delete(id)
        return "redirect:/board"
    }
}
