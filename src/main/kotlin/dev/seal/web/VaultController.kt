package dev.seal.web

import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.Track
import dev.seal.domain.Version
import dev.seal.service.ProjectService
import dev.seal.service.TrackService
import dev.seal.store.Age
import dev.seal.store.AgeStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.LocalDateTime

enum class VaultOrder(
    val label: String,
    /** The date of its Ableton project, or null to go by the exports. */
    val of: ((Age) -> LocalDateTime)?,
) {
    MODIFIED("Recently modified", Age::changedAt),
    CREATED("Recently created", Age::madeAt),
    EXPORTED("Recently exported", null),
}

/** A track, or an export that belongs to none yet. */
data class VaultRow(
    val name: String,
    /** What a search looks through. */
    val words: String,
    val href: String,
    val wave: Wave?,
    /** The project it is on, or that it is closed. */
    val label: String?,
    /** What it is sorted by: a date of its Ableton project, or of its last export. */
    val at: LocalDateTime?,
)

@Controller
class VaultController(
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val ages: AgeStore,
    private val trackService: TrackService,
    private val projects: ProjectService,
    private val views: Views,
) {
    @GetMapping("/tracks")
    fun page(
        @RequestParam(defaultValue = "MODIFIED") sort: VaultOrder,
        model: Model,
    ): String {
        val newestFirst = compareByDescending<VaultRow> { it.at }
        model.addAttribute("sort", sort)
        model.addAttribute("sorts", VaultOrder.entries)
        val (vault, loose) = if (sort.of == null) byExport() else byProject(sort.of)
        model.addAttribute("vault", vault.sortedWith(newestFirst))
        model.addAttribute("loose", loose.sortedWith(newestFirst))
        return "tracks"
    }

    /** What has no Ableton project comes apart, after everything that does. */
    private fun byProject(date: (Age) -> LocalDateTime): Pair<List<VaultRow>, List<VaultRow>> {
        val dates = ages.ofTracks().mapValues { date(it.value) }
        val exports = versions.lastExports()
        val (inLive, loose) = tracks.all().partition { it.id in dates || it.projectId != null }
        val rows = { of: List<Track> -> of.map { row(it, dates[it.id] ?: exports[it.id]) } }
        return rows(inLive) to rows(loose) + versions.unsorted().map(::row)
    }

    /** Every export has a date, so they are all one list; what was never exported ends it. */
    private fun byExport(): Pair<List<VaultRow>, List<VaultRow>> {
        val exports = versions.lastExports()
        return tracks.all().map { row(it, exports[it.id]) } + versions.unsorted().map(::row) to emptyList()
    }

    private fun row(
        track: Track,
        date: LocalDateTime?,
    ): VaultRow {
        val view = views.track(track, trackService.kindOf(track))
        val label =
            when {
                track.projectId != null -> label(projects.get(track.projectId), view)
                track.locked -> "Closed"
                else -> null
            }
        return VaultRow(
            name = track.name,
            words = listOfNotNull(track.name, track.alias).joinToString(" "),
            href = "/tracks/${track.id}",
            wave = view.wave,
            label = label,
            at = date,
        )
    }

    private fun label(
        project: Project,
        view: TrackView,
    ) = when {
        project.releasedAt == null -> "${project.name}, ${view.percent}%"
        project.kind == ProjectKind.SINGLE -> "Released"
        else -> "${project.name}, released"
    }

    private fun row(export: Version) =
        VaultRow(
            name = export.fileName,
            words = export.fileName,
            href = "/unsorted#export-${export.id}",
            wave = views.wave(null, export),
            label = null,
            at = export.exportedAt,
        )
}
