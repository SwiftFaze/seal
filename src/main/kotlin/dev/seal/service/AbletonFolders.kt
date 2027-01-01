package dev.seal.service

import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** An Ableton project folder and when its sets were saved, as far as Live's own files remember. */
data class AbletonProject(
    val path: Path,
    val name: String,
    val saves: Set<LocalDateTime>,
    val madeAt: LocalDateTime,
)

/** Finds Ableton projects by looking at names and dates only. It opens nothing and writes nothing. */
@Component
class AbletonFolders {
    fun find(root: Path): List<AbletonProject> {
        val found = mutableListOf<AbletonProject>()
        val visitor =
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    dir: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (dir == root || !isProject(dir)) return FileVisitResult.CONTINUE
                    runCatching { read(dir) }.getOrNull()?.takeIf { it.saves.isNotEmpty() }?.let(found::add)
                    return FileVisitResult.SKIP_SUBTREE
                }

                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ) = FileVisitResult.CONTINUE
            }
        Files.walkFileTree(root, emptySet<FileVisitOption>(), DEPTH, visitor)
        return found
    }

    private fun isProject(dir: Path) = dir.name.endsWith(SUFFIX) || dir.resolve("Ableton Project Info").isDirectory()

    private fun read(dir: Path): AbletonProject {
        val current = sets(dir).map { modified(it) }
        val backups =
            dir
                .resolve("Backup")
                .takeIf { it.isDirectory() }
                ?.let(::sets)
                .orEmpty()
        val saves = (current + backups.mapNotNull { stamp(it.name) }).toSet()
        return AbletonProject(dir, dir.name.removeSuffix(SUFFIX), saves, local(attributes(dir).creationTime()))
    }

    private fun attributes(dir: Path) = Files.readAttributes(dir, BasicFileAttributes::class.java)

    private fun sets(dir: Path) = dir.listDirectoryEntries().filter { it.extension.equals("als", ignoreCase = true) }

    /** Live names a backup after the moment it was made: "Name [2026-01-31 210530].als". */
    private fun stamp(fileName: String): LocalDateTime? {
        val text = STAMP.find(fileName)?.groupValues?.get(1) ?: return null
        return try {
            LocalDateTime.parse(text, STAMP_FORMAT)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    companion object {
        private const val SUFFIX = " Project"
        private const val DEPTH = 8
        private val STAMP = Regex("\\[(\\d{4}-\\d{2}-\\d{2} \\d{6})]")
        private val STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss")

        fun modified(file: Path): LocalDateTime = local(Files.getLastModifiedTime(file))

        private fun local(time: FileTime): LocalDateTime = LocalDateTime.ofInstant(time.toInstant(), ZoneId.systemDefault()).withNano(0)
    }
}
