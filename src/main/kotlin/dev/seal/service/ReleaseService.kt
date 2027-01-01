package dev.seal.service

import dev.seal.domain.EventKind
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.Track
import dev.seal.domain.TrackEvent
import dev.seal.domain.Version
import dev.seal.domain.WavShape
import dev.seal.store.CoverStore
import dev.seal.store.Export
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.LocalDateTime
import kotlin.io.path.name

/** An end file that was read through. */
data class EndFile(
    val title: String,
    val export: Export,
    val shape: WavShape,
)

/** Finds what was put in the folders of released music. Reads there, never writes. */
@Service
class ReleaseService(
    private val settings: SettingsService,
    private val folders: ReleaseFolders,
    private val projects: ProjectStore,
    private val library: Library,
    private val releases: Releases,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** How many releases are new. */
    fun find(problems: MutableList<String>): Int = settings.releases().sumOf { find(it, problems) }

    private fun find(
        folder: ReleaseFolder,
        problems: MutableList<String>,
    ): Int {
        val settledBy = LocalDateTime.now(clock).minusMinutes(SETTLE_MINUTES)
        val known = projects.all().filter { it.releasePath != null }.associateBy { it.releasePath }
        val (old, new) = folders.find(folder, settledBy).partition { it.path.toString() in known }
        old.forEach { release ->
            val project = known.getValue(release.path.toString())
            if (project.coverId == null) keepCover(project.id, release)
        }
        return new.count { add(folder, it, problems) }
    }

    private fun add(
        folder: ReleaseFolder,
        release: EndFiles,
        problems: MutableList<String>,
    ): Boolean =
        try {
            val id = releases.add(folder.alias, release, release.tracks.map { read(it, folder.alias) })
            id?.let { keepCover(it, release) }
            id != null
        } catch (e: IOException) {
            // Without its drive every other release would fail the same way.
            if (!Files.isDirectory(folder.path)) throw e
            log.warn("Could not read {}", release.path, e)
            problems += "${release.path.name}: ${e.message}"
            false
        }

    private fun read(
        file: Path,
        alias: String,
    ) = EndFile(
        title = ReleaseFolders.title(file, alias),
        export = Export(file.toString(), file.name, Files.size(file), AbletonFolders.modified(file)),
        shape = library.shape(file),
    )

    /** The first picture that opens. */
    private fun keepCover(
        projectId: Long,
        release: EndFiles,
    ) {
        val cover = release.pictures.firstNotNullOfOrNull { library.keepSmall(it, LocalDateTime.now(clock)) } ?: return
        releases.setCover(projectId, cover)
    }

    private companion object {
        /** A release folder that changed more recently than this may still be being filled. */
        const val SETTLE_MINUTES = 2L
    }
}

/** Turns end files into a released project. */
@Component
class Releases(
    private val projects: ProjectStore,
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val covers: CoverStore,
    private val clock: Clock,
) {
    private fun now() = LocalDateTime.now(clock)

    /** The released project, or null while its music is still being worked on in Seal. */
    @Transactional
    fun add(
        alias: String,
        release: EndFiles,
        files: List<EndFile>,
    ): Long? {
        val same = projects.all().filter { it.releasePath == null && isSame(it, alias, release.name) }
        val members = files.map { trackOf(it.title, alias) }
        val project = same.firstOrNull { it.releasedAt != null }
        val placed = members.mapNotNull { it?.projectId }.filter { it != project?.id }.mapNotNull(projects::find)
        if ((same + placed).any { it.releasedAt == null }) return null
        val target = project ?: insert(alias, release.name, files)
        projects.setReleasePath(target.id, release.path.toString())
        files.forEachIndexed { index, file ->
            val known = members[index]?.takeIf { it.projectId == null || it.projectId == target.id }
            finish(known, file, target, index + 1)
        }
        return target.id
    }

    private fun isSame(
        project: Project,
        alias: String,
        name: String,
    ) = ReleaseFolders.key(project.name) == ReleaseFolders.key(name) && isBy(project.alias, alias)

    private fun isBy(
        alias: String?,
        other: String,
    ) = alias == null || alias.equals(other, ignoreCase = true)

    /** The one track that goes by this name, if it isn't another alias's. */
    private fun trackOf(
        title: String,
        alias: String,
    ): Track? =
        tracks
            .names()
            .filter { ReleaseFolders.key(it.name) == ReleaseFolders.key(title) }
            .map { it.trackId }
            .distinct()
            .singleOrNull()
            ?.let(tracks::find)
            ?.takeIf { isBy(it.alias, alias) }

    private fun insert(
        alias: String,
        name: String,
        files: List<EndFile>,
    ): Project {
        val out = files.maxOf { it.export.exportedAt }
        val kind = if (files.size == 1) ProjectKind.SINGLE else ProjectKind.EP
        val day = out.toLocalDate()
        val plan = Project(0, name, kind, alias, day, day, true, true, null, false, out)
        return plan.copy(id = projects.insert(plan)).also(projects::update)
    }

    private fun finish(
        known: Track?,
        file: EndFile,
        project: Project,
        position: Int,
    ) {
        val at = file.export.exportedAt
        val id = known?.id ?: tracks.insert(file.title, now())
        if (known?.alias == null) tracks.describe(id, known?.name ?: file.title, project.alias)
        if (known?.projectId == null) tracks.place(id, project.id, position)
        if (known == null || !known.locked) {
            notes.shelveOpenTodos(id)
            tracks.lock(id, at)
            tracks.addEvent(TrackEvent(id, EventKind.LOCKED, at, null))
        }
        // Whatever was saved after it came out is no reason to ask about it now.
        tracks.leaveClosed(id, now())
        val shape = file.shape
        val version = Version(0, id, file.export.fileName, at, file.export.path, shape.seconds, shape.peaks, released = true)
        versions.insert(file.export, version)
        claim(id, file.title, project.alias.orEmpty())
    }

    /** Unsorted exports that go by exactly this name are older versions of it. */
    private fun claim(
        trackId: Long,
        title: String,
        alias: String,
    ) = versions
        .unsorted()
        .filter { ReleaseFolders.key(ReleaseFolders.title(Path.of(it.fileName), alias)) == ReleaseFolders.key(title) }
        .forEach { versions.assign(it.id, trackId) }

    @Transactional
    fun setCover(
        projectId: Long,
        path: String,
    ) {
        val project = projects.find(projectId) ?: return
        if (project.coverId != null) return
        projects.update(project.copy(coverId = covers.insert(path, Library.SMALL_TYPE, projectId, now())))
    }
}
