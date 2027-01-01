package dev.seal.web

import dev.seal.domain.Outcome
import dev.seal.domain.ProjectKind
import dev.seal.domain.RuleBroken
import dev.seal.service.CheckInService
import dev.seal.service.NudgeService
import dev.seal.service.ProjectService
import dev.seal.service.ScanService
import dev.seal.service.SettingsService
import dev.seal.service.TrackService
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate
import java.time.LocalDateTime

@Controller
class DashboardController(
    private val settings: SettingsService,
    private val projects: ProjectService,
    private val checkIn: CheckInService,
    private val nudges: NudgeService,
    private val scan: ScanService,
    private val views: Views,
    private val shelves: Shelves,
) {
    @GetMapping("/")
    fun dashboard(model: Model): String {
        if (settings.folders() == null) return "redirect:/settings"
        // The EP is what Now is about; a single runs under it, or takes its place.
        val active = projects.active().map(views::project).sortedBy { it.project.kind }
        val vault = shelves.vault()
        model.addAttribute("main", active.firstOrNull())
        model.addAttribute("second", active.getOrNull(1))
        model.addAttribute("vault", vault)
        model.addAttribute("reopened", nudges.situation().reopened)
        model.addAttribute("problems", scan.last?.problems.orEmpty())
        if (active.isEmpty()) model.addAttribute("recent", vault.take(RECENT).map { views.track(it, ProjectKind.SINGLE) })
        addCheckIn(model, active)
        return "dashboard"
    }

    private fun addCheckIn(
        model: Model,
        active: List<ProjectView>,
    ) {
        val open = checkIn.open()
        model.addAttribute("choices", active.flatMap { it.tracks }.filterNot { it.track.locked }.map { it.track })
        model.addAttribute("commitment", open)
        model.addAttribute("due", checkIn.due() != null)
        model.addAttribute("evidence", open?.let(checkIn::evidence))
        model.addAttribute("answered", checkIn.justAnswered())
        model.addAttribute("history", checkIn.answered().take(HISTORY))
    }

    @PostMapping("/commitments")
    fun commit(
        @RequestParam body: String,
        @RequestParam(required = false) trackId: Long?,
    ): String {
        checkIn.commit(body, trackId)
        return "redirect:/"
    }

    @PostMapping("/commitments/{id}/answer")
    fun answer(
        @PathVariable id: Long,
        @RequestParam outcome: Outcome,
    ): String {
        checkIn.answer(id, outcome)
        return "redirect:/"
    }

    @PostMapping("/commitments/{id}/undo")
    fun undo(
        @PathVariable id: Long,
    ): String {
        checkIn.undo(id)
        return "redirect:/"
    }

    private companion object {
        const val HISTORY = 4
        const val RECENT = 4
    }
}

@Controller
class SettingsController(
    private val settings: SettingsService,
    private val scan: ScanService,
) {
    @GetMapping("/settings")
    fun page(model: Model): String {
        model.addAttribute("folders", settings.folders())
        model.addAttribute("reminders", settings.reminders)
        model.addAttribute("releases", settings.releases())
        model.addAttribute("scan", scan.last)
        model.addAttribute("defaultSince", LocalDate.now().withDayOfYear(1))
        return "settings"
    }

    @PostMapping("/settings/folders")
    fun choose(
        @RequestParam projects: String,
        @RequestParam exports: String,
        @RequestParam library: String,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) since: LocalDate,
        redirect: RedirectAttributes,
    ): String {
        settings.choose(projects, exports, library, since)
        redirect.addFlashAttribute("said", "Folders saved.")
        return "redirect:/settings"
    }

    @PostMapping("/settings/releases")
    fun releases(
        @RequestParam form: MultiValueMap<String, String>,
        redirect: RedirectAttributes,
    ): String {
        settings.chooseReleases(form["alias"].orEmpty().zip(form["folder"].orEmpty()))
        redirect.addFlashAttribute("said", "Folders saved.")
        return "redirect:/settings"
    }

    @PostMapping("/settings/reminders")
    fun reminders(
        @RequestParam on: Boolean,
    ): String {
        settings.reminders = on
        return "redirect:/settings"
    }

    @PostMapping("/scan")
    fun scanNow(redirect: RedirectAttributes): String {
        if (settings.folders() == null) throw RuleBroken("Choose your folders first.")
        val report = scan.scan() ?: throw RuleBroken("A scan is already running.")
        val found = "${report.newTracks} new tracks, ${report.newVersions} new versions and ${report.newReleases} releases"
        redirect.addFlashAttribute("said", "Found $found.")
        return "redirect:/settings"
    }
}

/** An export that waits for its track, ready to be drawn. */
data class Stray(
    val id: Long,
    val fileName: String,
    val exportedAt: LocalDateTime,
    val wave: Wave,
)

/** Exports that could not be matched to a track by their name. */
@Controller
class UnsortedController(
    private val versions: VersionStore,
    private val tracks: TrackStore,
    private val service: TrackService,
    private val views: Views,
) {
    @GetMapping("/unsorted")
    fun page(model: Model): String {
        model.addAttribute("strays", versions.unsorted().map { Stray(it.id, it.fileName, it.exportedAt, views.wave(null, it)) })
        model.addAttribute("tracks", tracks.all())
        return "unsorted"
    }

    @PostMapping("/versions/{id}/assign")
    fun assign(
        @PathVariable id: Long,
        @RequestParam(required = false) trackId: Long?,
        redirect: RedirectAttributes,
    ): String {
        val track = service.get(trackId ?: throw RuleBroken("Choose a track first."))
        service.assign(id, track.id)
        redirect.addFlashAttribute("said", "Added to ${track.name}.")
        return "redirect:/unsorted"
    }

    /** For a file that never was an Ableton project here: it becomes a track of its own. */
    @PostMapping("/versions/{id}/new-track")
    fun newTrack(
        @PathVariable id: Long,
        redirect: RedirectAttributes,
    ): String {
        val version = versions.find(id) ?: throw RuleBroken("That file isn't here any more.")
        service.assign(id, service.create(version.fileName.substringBeforeLast('.')))
        redirect.addFlashAttribute("said", "Added as a new track.")
        return "redirect:/unsorted"
    }

    @PostMapping("/versions/{id}/dismiss")
    fun dismiss(
        @PathVariable id: Long,
        redirect: RedirectAttributes,
    ): String {
        versions.dismiss(id)
        redirect.addFlashAttribute("said", "Hidden.")
        return "redirect:/unsorted"
    }
}
