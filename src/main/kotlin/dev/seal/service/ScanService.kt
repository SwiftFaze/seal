package dev.seal.service

import dev.seal.domain.EventKind
import dev.seal.domain.Matching
import dev.seal.domain.TrackEvent
import dev.seal.domain.Version
import dev.seal.store.Export
import dev.seal.store.Folder
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.LocalDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

data class ScanReport(
    val at: LocalDateTime,
    val newTracks: Int,
    val newVersions: Int,
    val newReleases: Int,
    val problems: List<String>,
)

/** Brings Seal up to date with what happened in Live and in the exports folder. Reads there, never writes. */
@Service
class ScanService(
    private val settings: SettingsService,
    private val ableton: AbletonFolders,
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val library: Library,
    private val releases: ReleaseService,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val running = ReentrantLock()

    @Volatile
    private var latest: ScanReport? = null

    val last: ScanReport? get() = latest

    val busy: Boolean get() = running.isLocked

    /** Null when no folders are chosen yet or another scan is still going. */
    fun scan(): ScanReport? {
        val folders = settings.folders() ?: return null
        if (!running.tryLock()) return null
        try {
            val problems = mutableListOf<String>()
            val newTracks = attempt("Ableton projects", problems) { findTracks(folders) } ?: 0
            val newVersions = attempt("exports", problems) { findVersions(folders, problems) } ?: 0
            val newReleases = attempt("releases", problems) { releases.find(problems) } ?: 0
            noticeReopened()
            return ScanReport(LocalDateTime.now(clock), newTracks, newVersions, newReleases, problems).also { latest = it }
        } finally {
            running.unlock()
        }
    }

    private fun <T> attempt(
        what: String,
        problems: MutableList<String>,
        work: () -> T,
    ): T? =
        try {
            work()
        } catch (e: IOException) {
            log.warn("Scanning {} failed", what, e)
            problems += "The $what folder couldn't be read."
            null
        }

    private fun findTracks(folders: Folders): Int {
        val since = folders.since.atStartOfDay()
        var added = 0
        for (project in ableton.find(folders.projects)) {
            val known = tracks.folders()
            val path = project.path.toString()
            val folder = known.firstOrNull { it.path == path } ?: moved(project, known)
            if (folder == null && project.saves.none { it >= since }) continue
            val trackId = folder?.trackId ?: add(project).also { added++ }
            tracks.addSaves(trackId, project.saves)
            tracks.folderMade(path, project.madeAt)
        }
        return added
    }

    /** A folder tidied away into another one is still the same track. */
    private fun moved(
        project: AbletonProject,
        known: List<Folder>,
    ): Folder? {
        val before = known.singleOrNull { it.name == project.name && !Files.exists(Path.of(it.path)) } ?: return null
        tracks.moveFolder(before.path, project.path.toString())
        return before
    }

    private fun add(project: AbletonProject): Long {
        val id = tracks.insert(project.name, LocalDateTime.now(clock))
        tracks.addFolder(Folder(project.path.toString(), project.name, id))
        return id
    }

    private fun findVersions(
        folders: Folders,
        problems: MutableList<String>,
    ): Int {
        val settled = LocalDateTime.now(clock).minusSeconds(SETTLE_SECONDS)
        return folders.exports
            .listDirectoryEntries()
            .filter { it.extension.equals("wav", ignoreCase = true) && it.isRegularFile() }
            .mapNotNull { file -> runCatching { file to export(file) }.getOrNull() }
            .filter { (_, export) -> export.exportedAt >= folders.since.atStartOfDay() && export.exportedAt <= settled }
            .filterNot { (_, export) -> versions.known(export) }
            .sortedBy { (_, export) -> export.exportedAt }
            .count { (file, export) -> keep(file, export, problems) }
    }

    private fun export(file: Path) = Export(file.toString(), file.name, Files.size(file), AbletonFolders.modified(file))

    private fun keep(
        file: Path,
        export: Export,
        problems: MutableList<String>,
    ): Boolean =
        try {
            val stored = library.keepWav(file, export.exportedAt)
            if (export(file) != export) {
                // Live was still writing it: leave it for the next scan.
                library.delete(stored.path)
                false
            } else {
                save(export, stored)
                true
            }
        } catch (e: IOException) {
            log.warn("Could not keep {}", file, e)
            problems += "${file.name}: ${e.message}"
            false
        }

    private fun save(
        export: Export,
        stored: Library.Stored,
    ) {
        val trackId = versions.trackOfFileName(export.fileName) ?: Matching.trackOf(export.fileName, tracks.names())
        val shape = stored.shape
        versions.insert(export, Version(0, trackId, export.fileName, export.exportedAt, stored.path, shape.seconds, shape.peaks))
    }

    /** Saving a closed track in Live is noted once a day, so it can be asked about. */
    private fun noticeReopened() {
        for (track in tracks.all().filter { it.reopened }) {
            val savedAt = track.lastSavedAt!!
            val noted = tracks.events(track.id).any { it.kind == EventKind.REOPENED && it.at.toLocalDate() == savedAt.toLocalDate() }
            if (!noted) tracks.addEvent(TrackEvent(track.id, EventKind.REOPENED, savedAt, null))
        }
    }

    private companion object {
        /** A file touched more recently than this may still be being written. */
        const val SETTLE_SECONDS = 10L
    }
}
