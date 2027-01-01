package dev.seal.service

import dev.seal.domain.RuleBroken
import dev.seal.store.SettingsStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.time.LocalDate

/** Where the music is. [library] is Seal's own folder, the only one of the three it writes to. */
data class Folders(
    val projects: Path,
    val exports: Path,
    val library: Path,
    val since: LocalDate,
)

/** Where the end files of everything released under one alias are. */
data class ReleaseFolder(
    val alias: String,
    val path: Path,
)

@Service
class SettingsService(
    private val store: SettingsStore,
) {
    /** Null until the folders are chosen. */
    fun folders(): Folders? {
        val projects = store.get(PROJECTS) ?: return null
        val exports = store.get(EXPORTS) ?: return null
        val library = store.get(LIBRARY) ?: return null
        val since = store.get(SINCE) ?: return null
        return Folders(Path.of(projects), Path.of(exports), Path.of(library), LocalDate.parse(since))
    }

    @Transactional
    fun choose(
        projects: String,
        exports: String,
        library: String,
        since: LocalDate,
    ) {
        val projectsPath = existing(projects, "Ableton projects folder")
        val exportsPath = existing(exports, "exports folder")
        val libraryPath = path(library, "library folder")
        if (listOf(projectsPath, exportsPath).any { libraryPath.startsWith(it) || it.startsWith(libraryPath) }) {
            throw RuleBroken("Seal's library needs a folder of its own, apart from your projects and exports.")
        }
        runCatching { Files.createDirectories(libraryPath) }
            .onFailure { throw RuleBroken("The library folder can't be created: $libraryPath") }
        store.set(PROJECTS, projectsPath.toString())
        store.set(EXPORTS, exportsPath.toString())
        store.set(LIBRARY, libraryPath.toString())
        store.set(SINCE, since.toString())
    }

    fun releases(): List<ReleaseFolder> =
        store.get(RELEASES).orEmpty().lines().filter { it.isNotBlank() }.map {
            ReleaseFolder(it.substringBefore('\t'), Path.of(it.substringAfter('\t')))
        }

    /** Each alias with its folder; an empty pair is left out. */
    fun chooseReleases(pairs: List<Pair<String, String>>) {
        val library = library()
        val chosen =
            pairs.filterNot { (alias, folder) -> alias.isBlank() && folder.isBlank() }.map { (alias, folder) ->
                val name = required(alias, "Say which alias the folder is for.")
                val path = existing(folder, "folder for $name")
                if (library.startsWith(path) || path.startsWith(library)) throw RuleBroken("That is Seal's own folder: $path")
                "$name\t$path"
            }
        store.set(RELEASES, chosen.distinct().joinToString("\n"))
    }

    var reminders: Boolean
        get() = store.get(REMINDERS) != "off"
        set(on) = store.set(REMINDERS, if (on) "on" else "off")

    fun library(): Path = folders()?.library ?: throw RuleBroken("Choose your folders in Settings first.")

    private fun existing(
        text: String,
        what: String,
    ): Path = path(text, what).also { if (!Files.isDirectory(it)) throw RuleBroken("The $what isn't there: $it") }

    private fun path(
        text: String,
        what: String,
    ): Path {
        val path =
            try {
                Path.of(text.trim().trim('"'))
            } catch (_: InvalidPathException) {
                throw RuleBroken("The $what isn't a valid path.")
            }
        if (!path.isAbsolute) throw RuleBroken("Give the $what as a full path, starting with its drive.")
        return path.normalize()
    }

    private companion object {
        const val PROJECTS = "folder.projects"
        const val EXPORTS = "folder.exports"
        const val LIBRARY = "folder.library"
        const val RELEASES = "folder.releases"
        const val SINCE = "import.since"
        const val REMINDERS = "reminders"
    }
}
