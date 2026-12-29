package dev.seal.service

import dev.seal.domain.BoardItem
import dev.seal.domain.BoardKind
import dev.seal.domain.BoardRules
import dev.seal.domain.RuleBroken
import dev.seal.store.BoardStore
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.net.URI
import java.time.Clock
import java.time.LocalDateTime

/** What a board item is pinned to: a track, a project, or nothing. */
data class Pin(
    val trackId: Long? = null,
    val projectId: Long? = null,
)

@Service
class BoardService(
    private val board: BoardStore,
    private val library: Library,
    private val clock: Clock,
) {
    fun get(id: Long): BoardItem = board.find(id) ?: throw RuleBroken("That isn't on the board any more.")

    fun addLink(
        url: String,
        title: String,
        pin: Pin,
    ) {
        val link = url.trim()
        if (!BoardRules.isWebLink(link)) throw RuleBroken("Paste a full link, starting with https://")
        val name = title.trim().ifEmpty { URI(link).host.removePrefix("www.") }
        board.insert(BoardItem(0, BoardKind.LINK, name, link, null, null, false, pin.trackId, pin.projectId), LocalDateTime.now(clock))
    }

    fun addFile(
        file: MultipartFile,
        title: String,
        pin: Pin,
    ) {
        if (file.isEmpty) throw RuleBroken("Choose a file first.")
        val now = LocalDateTime.now(clock)
        val (path, type) = library.keepForBoard(file, now)
        val kind = if (type.startsWith("image/")) BoardKind.IMAGE else BoardKind.AUDIO
        val name = title.trim().ifEmpty { file.originalFilename?.substringBeforeLast('.') ?: "Untitled" }
        board.insert(BoardItem(0, kind, name, null, path, type, false, pin.trackId, pin.projectId), now)
    }

    fun pin(
        id: Long,
        pin: Pin,
        cover: Boolean,
    ) {
        val item = get(id)
        board.update(item.copy(trackId = pin.trackId, projectId = pin.projectId, cover = cover && item.kind == BoardKind.IMAGE))
    }

    fun delete(id: Long) {
        val item = get(id)
        board.delete(id)
        item.storedPath?.let(library::delete)
    }
}
