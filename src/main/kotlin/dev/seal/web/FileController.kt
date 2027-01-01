package dev.seal.web

import dev.seal.service.CoverService
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.Duration

/** What the player needs to draw a version. */
data class VersionInfo(
    val id: Long,
    val trackId: Long?,
    val track: String,
    val fileName: String,
    val seconds: Double,
    val peaks: List<Int>,
)

/** Audio and images from Seal's library. Spring answers byte ranges, so seeking in a long WAV is immediate. */
@RestController
class FileController(
    private val versions: VersionStore,
    private val tracks: TrackStore,
    private val covers: CoverService,
) {
    @GetMapping("/versions/{id}/info")
    fun info(
        @PathVariable id: Long,
    ): ResponseEntity<VersionInfo> {
        val version = versions.find(id) ?: return ResponseEntity.notFound().build()
        val track = version.trackId?.let(tracks::find)
        return ResponseEntity.ok(
            VersionInfo(id, track?.id, track?.name ?: "Unsorted", version.fileName, version.seconds, version.peaks),
        )
    }

    @GetMapping("/versions/{id}/audio")
    fun audio(
        @PathVariable id: Long,
    ): ResponseEntity<Resource> {
        val version = versions.find(id) ?: return ResponseEntity.notFound().build()
        val type = if (version.storedPath.endsWith(".mp3", ignoreCase = true)) "audio/mpeg" else "audio/wav"
        return serve(version.storedPath, type)
    }

    @GetMapping("/covers/{id}")
    fun cover(
        @PathVariable id: Long,
    ): ResponseEntity<Resource> {
        val cover = covers.find(id) ?: return ResponseEntity.notFound().build()
        return serve(cover.path, cover.mediaType)
    }

    private fun serve(
        path: String,
        type: String,
    ): ResponseEntity<Resource> {
        val file = FileSystemResource(path)
        if (!file.exists()) return ResponseEntity.notFound().build()
        return ResponseEntity
            .ok()
            .contentType(MediaType.parseMediaType(type))
            .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
            .body(file)
    }
}
