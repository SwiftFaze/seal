package dev.seal.service

import dev.seal.domain.Nudge
import dev.seal.domain.Nudging
import dev.seal.domain.Situation
import dev.seal.store.JournalStore
import dev.seal.store.SettingsStore
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

@Service
class NudgeService(
    private val settings: SettingsService,
    private val projects: ProjectService,
    private val checkIn: CheckInService,
    private val journal: JournalStore,
    private val notifier: Notifier,
    private val clock: Clock,
) {
    fun situation(): Situation {
        val active = projects.active()
        val members = active.flatMap { it.tracks }
        return Situation(
            dueCommitment = checkIn.due(),
            reopened = members.filter { it.reopened },
            focused = members.filter { it.focused && !it.locked },
            behind = active.filter { it.pace.behind }.map { it.project to it.pace },
        )
    }

    fun nudge(): Nudge? {
        if (!settings.reminders) return null
        val now = LocalDateTime.now(clock)
        val today = now.toLocalDate()
        val nudge = Nudging.pick(now, situation(), journal.sent(today.minusDays(REMEMBER_DAYS))) ?: return null
        if (!notifier.notify(nudge)) return null
        journal.record(today, nudge)
        return nudge
    }

    private companion object {
        const val REMEMBER_DAYS = 14L
    }
}

/** A dated copy of the database next to the audio, so notes do not live on one drive only. */
@Service
class SafetyCopy(
    private val settings: SettingsService,
    private val store: SettingsStore,
    private val clock: Clock,
) {
    @Throws(IOException::class)
    fun makeToday() {
        val folder = settings.folders()?.library ?: return
        val home = Files.createDirectories(folder.resolve("database"))
        val today = home.resolve("seal-${LocalDate.now(clock)}.db")
        if (Files.exists(today)) return
        store.copyDatabaseTo(today.toString())
        home
            .listDirectoryEntries("seal-*.db")
            .sortedByDescending { it.name }
            .drop(KEEP)
            .forEach(Files::deleteIfExists)
    }

    private companion object {
        const val KEEP = 14
    }
}

/** The quiet background work: look at the folders, note the progress, and say something if it matters. */
@Component
@ConditionalOnProperty("seal.rounds", havingValue = "true", matchIfMissing = true)
class Rounds(
    private val scan: ScanService,
    private val projects: ProjectService,
    private val nudges: NudgeService,
    private val copies: SafetyCopy,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "PT10M")
    fun go() {
        scan.scan()
        projects.logProgress()
        try {
            copies.makeToday()
        } catch (e: IOException) {
            log.warn("No safety copy today: {}", e.message)
        }
        nudges.nudge()
    }
}
