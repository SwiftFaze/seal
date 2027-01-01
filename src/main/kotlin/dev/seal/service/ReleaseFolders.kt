package dev.seal.service

import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import java.time.LocalDateTime
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readLines

/** A release as it lies in its folder: the end file of each track, in order, and the pictures next to them. */
data class EndFiles(
    val path: Path,
    val name: String,
    val tracks: List<Path>,
    val pictures: List<Path>,
)

/** Reads a folder of releases: one folder each, or a loose file for a single without artwork. */
@Component
class ReleaseFolders {
    fun find(
        folder: ReleaseFolder,
        settledBy: LocalDateTime,
    ): List<EndFiles> {
        val (folders, files) = folder.path.listDirectoryEntries().partition { it.isDirectory() }
        val inFolders = folders.mapNotNull { inFolder(it, folder.alias) }
        val taken = inFolders.flatMap { release -> release.tracks.map { key(title(it, folder.alias)) } + key(release.name) }.toSet()
        val loose =
            (audio(files, "wav") + audio(files, "mp3"))
                .groupBy { key(title(it, folder.alias)) }
                .filterKeys { it !in taken }
                .values
                .map { same -> tracksOf(same).maxBy(Files::size) }
                .map { EndFiles(it, title(it, folder.alias), listOf(it), emptyList()) }
        return (inFolders + loose).filter { settled(it, settledBy) }
    }

    private fun inFolder(
        folder: Path,
        alias: String,
    ): EndFiles? {
        val files = folder.listDirectoryEntries().filter { it.isRegularFile() }
        val own = key(folder.name)
        val tracks =
            tracksOf(files)
                .sortedWith(compareBy({ key(title(it, alias)) != own }, { it.nameWithoutExtension.lowercase() }))
                .distinctBy(Files::size)
        if (tracks.isEmpty()) return null
        val name = if (tracks.size == 1) title(tracks.single(), alias) else folder.name
        return EndFiles(folder, name, inOrder(tracks, files, alias), pictures(files, tracks, folder))
    }

    /** The WAVs, or the MP3s of a release that has none. */
    private fun tracksOf(files: List<Path>): List<Path> = audio(files, "wav").ifEmpty { audio(files, "mp3") }

    private fun audio(
        files: List<Path>,
        type: String,
    ) = files.filter { it.extension.equals(type, ignoreCase = true) }

    /** As numbered in a README.md next to them, otherwise by name. */
    private fun inOrder(
        tracks: List<Path>,
        files: List<Path>,
        alias: String,
    ): List<Path> {
        val readme = files.firstOrNull { it.name.equals("README.md", ignoreCase = true) }
        val lines = readme?.readLines().orEmpty()
        val listed = lines.mapNotNull(NUMBERED::find).map { key(it.groupValues[1]) }
        val place = { file: Path -> listed.indexOf(key(title(file, alias))).let { if (it < 0) listed.size else it } }
        return tracks.sortedWith(compareBy(place, { it.nameWithoutExtension.lowercase() }))
    }

    /** The likeliest cover first: named after the release, then one called a cover, then the newest. */
    private fun pictures(
        files: List<Path>,
        tracks: List<Path>,
        folder: Path,
    ): List<Path> {
        val names = (tracks.map { it.nameWithoutExtension } + folder.name).map(::key).toSet()
        return files
            .filter { it.extension.lowercase() in PICTURES }
            .sortedWith(
                compareBy<Path>({ key(it.nameWithoutExtension) !in names }, { "cover" !in it.name.lowercase() })
                    .thenByDescending { Files.getLastModifiedTime(it) },
            )
    }

    private fun settled(
        release: EndFiles,
        by: LocalDateTime,
    ) = release.tracks.plusElement(release.path).all { AbletonFolders.modified(it) <= by }

    companion object {
        private val PICTURES = setOf("png", "jpg", "jpeg", "gif")
        private val NUMBERED = Regex("""^\s*\d+[.)]\s+(.+)$""")

        /** What a track is called by its end file: "ALIAS - Name.wav" is "Name". */
        fun title(
            file: Path,
            alias: String,
        ): String {
            val name = file.nameWithoutExtension.trim()
            val prefix = "$alias - "
            return if (name.startsWith(prefix, ignoreCase = true)) name.substring(prefix.length).trim() else name
        }

        /** Two names that only differ in case or in how their accents are stored are the same. */
        fun key(name: String): String = Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase()
    }
}
