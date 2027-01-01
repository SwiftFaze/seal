package dev.seal.web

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
    val of: (Age) -> LocalDateTime,
) {
    MODIFIED("Recently modified", Age::changedAt),
    CREATED("Recently created", Age::madeAt),
}

/** A track, or an export that belongs to none yet. */
data class VaultRow(
    val name: String,
    /** What a search looks through. */
    val words: String,
    val href: String,
    val wave: Wave?,
    val line: String,
    /** What it is sorted by: a date of its Ableton project, or without one, of its export. */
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
    private val format: Format,
) {
    @GetMapping("/tracks")
    fun page(
        @RequestParam(defaultValue = "MODIFIED") sort: VaultOrder,
        model: Model,
    ): String {
        val dates = ages.ofTracks().mapValues { sort.of(it.value) }
        val (placed, free) = tracks.all().partition { it.projectId != null }
        val (inLive, loose) = free.partition { it.id in dates }
        val newestFirst = compareByDescending<VaultRow> { it.at }
        model.addAttribute("sort", sort)
        model.addAttribute("sorts", VaultOrder.entries)
        model.addAttribute("vault", inLive.map { row(it, dates[it.id]) }.sortedWith(newestFirst))
        model.addAttribute("loose", (loose.map { row(it, null) } + versions.unsorted().map(::row)).sortedWith(newestFirst))
        model.addAttribute("placed", placed.map { row(it, dates[it.id]) }.sortedWith(newestFirst))
        return "tracks"
    }

    private fun row(
        track: Track,
        date: LocalDateTime?,
    ): VaultRow {
        val view = views.track(track, trackService.kindOf(track))
        val at = date ?: view.latest?.exportedAt
        val line =
            when {
                track.projectId != null -> "${projects.get(track.projectId).name}, ${view.percent}%"
                track.locked -> "closed"
                else -> at?.let(format::ago).orEmpty()
            }
        return VaultRow(
            name = track.name,
            words = listOfNotNull(track.name, track.alias).joinToString(" "),
            href = "/tracks/${track.id}",
            wave = view.wave,
            line = line,
            at = at,
        )
    }

    private fun row(export: Version) =
        VaultRow(
            name = export.fileName,
            words = export.fileName,
            href = "/unsorted#export-${export.id}",
            wave = views.wave(null, export),
            line = format.ago(export.exportedAt),
            at = export.exportedAt,
        )
}
