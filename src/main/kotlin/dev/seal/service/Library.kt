package dev.seal.service

import dev.seal.domain.BoardRules
import dev.seal.domain.RuleBroken
import dev.seal.domain.Wav
import dev.seal.domain.WavShape
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Seal's own folder: a copy of every exported version, and what was put on the board. */
@Service
class Library(
    private val settings: SettingsService,
) {
    data class Stored(
        val path: String,
        val shape: WavShape,
    )

    /** Copies a WAV in and reads its shape from the copy, so the original is opened once and never written. */
    fun keepWav(
        source: Path,
        exportedAt: LocalDateTime,
    ): Stored =
        store("versions", "${exportedAt.format(STAMP)}-${source.fileName}") { target ->
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }.let { path -> Stored(path.toString(), shapeOrDelete(path)) }

    fun keepWav(
        upload: MultipartFile,
        exportedAt: LocalDateTime,
    ): Stored =
        store("versions", "${exportedAt.format(STAMP)}-${fileName(upload)}") { target ->
            upload.inputStream.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        }.let { path ->
            try {
                Stored(path.toString(), shapeOrDelete(path))
            } catch (e: IOException) {
                throw RuleBroken("That file can't be read as a WAV: ${e.message}", e)
            }
        }

    /** The stored path and media type of a file added to the board. */
    fun keepForBoard(
        upload: MultipartFile,
        at: LocalDateTime,
    ): Pair<String, String> {
        val type =
            upload.inputStream.use { BoardRules.mediaType(it.readNBytes(BoardRules.SNIFF_BYTES)) }
                ?: throw RuleBroken("The board takes images (PNG, JPEG, GIF, WebP) and audio (WAV, MP3, FLAC, OGG, M4A).")
        val path =
            store("board", "${at.format(STAMP)}-${fileName(upload)}") { target ->
                upload.inputStream.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
            }
        return path.toString() to type
    }

    fun delete(path: String) {
        val file = Path.of(path).normalize()
        if (file.startsWith(settings.library())) Files.deleteIfExists(file)
    }

    private fun shapeOrDelete(path: Path): WavShape =
        try {
            Files.newInputStream(path).use(Wav::read)
        } catch (e: IOException) {
            Files.deleteIfExists(path)
            throw e
        }

    /** Writes under a temporary name first, so a copy that was interrupted is never mistaken for a whole one. */
    private fun store(
        folder: String,
        name: String,
        write: (Path) -> Unit,
    ): Path {
        val home = Files.createDirectories(settings.library().resolve(folder))
        val partial = Files.createTempFile(home, "copying-", ".part")
        try {
            write(partial)
            return Files.move(partial, free(home, name))
        } finally {
            Files.deleteIfExists(partial)
        }
    }

    private fun free(
        home: Path,
        name: String,
    ): Path = generateSequence(1) { it + 1 }.map { home.resolve(if (it == 1) name else "$it-$name") }.first { !Files.exists(it) }

    private fun fileName(upload: MultipartFile): String =
        upload.originalFilename
            .orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[<>:\"|?*\\p{Cntrl}]"), "_")
            .takeLast(MAX_NAME)
            .ifBlank { "upload" }

    private companion object {
        const val MAX_NAME = 120
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
