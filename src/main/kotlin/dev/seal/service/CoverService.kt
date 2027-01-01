package dev.seal.service

import dev.seal.domain.Cover
import dev.seal.domain.RuleBroken
import dev.seal.store.CoverStore
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.time.Clock
import java.time.LocalDateTime

@Service
class CoverService(
    private val covers: CoverStore,
    private val projects: ProjectService,
    private val library: Library,
    private val clock: Clock,
) {
    fun find(id: Long): Cover? = covers.find(id)

    /** Copies an image in as a project's cover. The one it had before goes. */
    fun replace(
        projectId: Long,
        file: MultipartFile,
    ) {
        val project = projects.get(projectId)
        if (project.releasedAt != null) throw RuleBroken("It's released. Its cover stays as it is.")
        if (file.isEmpty) throw RuleBroken("Choose a file first.")
        val now = LocalDateTime.now(clock)
        val (path, type) = library.keepCover(file, now)
        projects.setCover(projectId, covers.insert(path, type, projectId, now))
        project.coverId?.let(::delete)
    }

    fun delete(id: Long) {
        val cover = covers.find(id) ?: return
        covers.delete(id)
        library.delete(cover.path)
    }
}
