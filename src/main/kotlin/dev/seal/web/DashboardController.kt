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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate

@Controller
class DashboardController(
    private val settings: SettingsService,
    private val projects: ProjectService,
    private val checkIn: CheckInService,
    private val nudges: NudgeService,
    private val scan: ScanService,
    private val views: Views,
) {
    @GetMapping("/")
    fun dashboard(model: Model): String {
        if (settings.folders() == null) return "redirect:/settings"
        val active = projects.active().map(views::project)
        val open = checkIn.open()
        val members = active.flatMap { it.tracks }
        model.addAttribute("ep", active.firstOrNull { it.project.kind == ProjectKind.EP })
        model.addAttribute("single", active.firstOrNull { it.project.kind == ProjectKind.SINGLE })
        model.addAttribute("focus", members.filter { it.track.focused && !it.track.locked })
        model.addAttribute("choices", members.filterNot { it.track.locked }.map { it.track })
        model.addAttribute("commitment", open)
        model.addAttribute("due", checkIn.due() != null)
        model.addAttribute("evidence", open?.let(checkIn::evidence))
        model.addAttribute("history", checkIn.answered().take(HISTORY))
        model.addAttribute("reopened", nudges.situation().reopened)
        model.addAttribute("scan", scan.last)
        return "dashboard"
    }

    @PostMapping("/scan")
    fun scanNow(redirect: RedirectAttributes): String {
        val report = scan.scan() ?: throw RuleBroken("Seal is already looking through your folders. Try again in a minute.")
        redirect.addFlashAttribute("said", "Found ${report.newTracks} new tracks and ${report.newVersions} new versions.")
        return "redirect:/"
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

    private companion object {
        const val HISTORY = 8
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
        redirect.addFlashAttribute("said", "Folders saved. Press Scan now on the dashboard, or wait a few minutes.")
        return "redirect:/"
    }

    @PostMapping("/settings/reminders")
    fun reminders(
        @RequestParam on: Boolean,
    ): String {
        settings.reminders = on
        return "redirect:/settings"
    }
}

/** Exports that could not be matched to a track by their name. */
@Controller
class UnsortedController(
    private val versions: VersionStore,
    private val tracks: TrackStore,
    private val service: TrackService,
) {
    @GetMapping("/unsorted")
    fun page(model: Model): String {
        model.addAttribute("versions", versions.unsorted())
        model.addAttribute("tracks", tracks.all())
        return "unsorted"
    }

    @PostMapping("/versions/{id}/assign")
    fun assign(
        @PathVariable id: Long,
        @RequestParam(required = false) trackId: Long?,
    ): String {
        service.assign(id, trackId ?: throw RuleBroken("Choose a track first."))
        return "redirect:/unsorted"
    }

    /** For a file that never was an Ableton project here: it becomes a track of its own. */
    @PostMapping("/versions/{id}/new-track")
    fun newTrack(
        @PathVariable id: Long,
    ): String {
        val version = versions.find(id) ?: throw RuleBroken("That file isn't here any more.")
        service.assign(id, service.create(version.fileName.substringBeforeLast('.')))
        return "redirect:/unsorted"
    }

    @PostMapping("/versions/{id}/dismiss")
    fun dismiss(
        @PathVariable id: Long,
    ): String {
        versions.dismiss(id)
        return "redirect:/unsorted"
    }
}
