package dev.seal.web

import dev.seal.domain.Drawing
import dev.seal.domain.Note
import dev.seal.domain.NoteKind
import dev.seal.domain.Pace
import dev.seal.domain.Progress
import dev.seal.domain.ProjectKind
import dev.seal.domain.Stage
import dev.seal.domain.Track
import dev.seal.domain.Version
import dev.seal.service.Standing
import dev.seal.store.NoteStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class StageCell(
    val stage: Stage,
    val label: String,
    val weight: Int,
    val done: Boolean,
    val current: Boolean,
    /** How much of the cell is filled, from 0 to 100. */
    val filled: Int,
)

/** An export, ready to be drawn: its loudness from 0 to 100, and how much of it is written, from 0 to 1. */
data class Wave(
    val versionId: Long,
    val seconds: Double,
    val outline: String,
    val written: Double,
)

data class TrackView(
    val track: Track,
    val percent: Int,
    val cells: List<StageCell>,
    val now: String,
    val latest: Version?,
    /** What the drawing of its newest export needs. */
    val wave: Wave?,
    /** The set was saved after the last export, so what plays is not what is in Live. */
    val stale: Boolean,
    val next: List<Note>,
    /** Every stage is ticked and only closing or releasing is left. */
    val ready: Boolean,
    /** One of the two EP tracks in focus. A single is always what you work on, so it doesn't say so. */
    val inFocus: Boolean,
) {
    /** Each stage's worth and how full it is, for the outer circle of the ring. */
    val arcs get() = cells.joinToString("|") { "${it.weight}:${it.filled}" }
    val sectionsDone get() = track.sections.count { it.done }
}

data class ProjectView(
    val standing: Standing,
    val tracks: List<TrackView>,
    /** Its date, and where it is heading. */
    val heading: String,
    /** The same with what was planned for today, for where no drawing shows it. */
    val dueLine: String,
) {
    val project get() = standing.project
    val percent get() = standing.percent
    val closed get() = tracks.count { it.track.locked }

    val stages get() = Stage.of(project.kind).joinToString("|") { "${it.label}:${it.weight(project.kind)}" }

    /** Its tracks as one row of waveforms; a track with no export leaves an empty place. */
    val waves get() = tracks.joinToString(";") { it.wave?.outline.orEmpty() }
    val playable get() = tracks.mapNotNull { it.latest?.id }.joinToString(",")

    /** A single's artwork is a stage of its track, an EP's a step of its own. */
    val artworkDone get() = if (project.kind == ProjectKind.EP) project.artworkDone else artworkOfTracks
    private val artworkOfTracks get() = tracks.isNotEmpty() && tracks.all { Progress.isDone(Stage.ARTWORK, it.track) }

    /** For a single: everything but the artwork is ticked. */
    val musicDone get() = tracks.isNotEmpty() && tracks.all { view -> view.cells.all { it.done || it.stage == Stage.ARTWORK } }

    /** Whether releasing would go through, so the button only shows up when it works. */
    val ready get() = tracks.isNotEmpty() && if (project.kind == ProjectKind.EP) readyEp else tracks.all { it.ready || it.track.locked }
    private val readyEp get() = closed == tracks.size && project.orderDone && project.artworkDone
}

@Component
class Views(
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val format: Format,
    private val clock: Clock,
) {
    fun track(
        track: Track,
        kind: ProjectKind,
    ): TrackView {
        val latest = versions.ofTrack(track.id).firstOrNull()
        val current = Progress.current(track, kind)
        val open = notes.ofTrack(track.id).filter { !it.done && it.kind in setOf(NoteKind.FIX, NoteKind.TODO) }
        return TrackView(
            track = track,
            percent = Progress.ofTrack(track, kind),
            cells = Stage.of(kind).map { cell(it, track, kind, current) },
            now = now(track, current, kind),
            latest = latest,
            wave = latest?.let { wave(track, it) },
            stale = isStale(track, latest),
            next = open.sortedBy { it.kind != NoteKind.FIX },
            ready = current == null && !track.locked,
            inFocus = track.focused && !track.locked && kind == ProjectKind.EP,
        )
    }

    private fun now(
        track: Track,
        current: Stage?,
        kind: ProjectKind,
    ) = when {
        track.locked -> "Closed"
        current != null -> current.label
        kind == ProjectKind.SINGLE -> "Ready to release"
        else -> "Ready to close"
    }

    private fun cell(
        stage: Stage,
        track: Track,
        kind: ProjectKind,
        current: Stage?,
    ): StageCell {
        val done = Progress.isDone(stage, track)
        val sections = track.sections.takeIf { stage == Stage.ARRANGEMENT && it.isNotEmpty() }
        val filled = if (done) FULL else sections?.let { all -> all.count { it.done } * FULL / all.size } ?: 0
        return StageCell(stage, stage.label, stage.weight(kind), done, stage == current && !track.locked, filled)
    }

    private fun isStale(
        track: Track,
        latest: Version?,
    ): Boolean {
        val saved = track.lastSavedAt ?: return false
        return latest == null || ChronoUnit.HOURS.between(latest.exportedAt, saved) >= 1
    }

    fun wave(
        track: Track?,
        version: Version,
    ) = Wave(
        versionId = version.id,
        seconds = version.seconds,
        outline = Drawing.outline(version.peaks).joinToString(","),
        written = track?.let { Drawing.written(it, version.seconds) } ?: 1.0,
    )

    fun project(standing: Standing) =
        ProjectView(standing, standing.tracks.map { track(it, standing.project.kind) }, heading(standing), dueLine(standing))

    /** Whether a track was saved, for each of the last two months' days, oldest first. */
    fun lastDays(sessions: List<LocalDate>): List<HeatDay> {
        val worked = sessions.toSet()
        val today = LocalDate.now(clock)
        return (DAYS_SHOWN - 1 downTo 0L).map {
            val day = today.minusDays(it)
            if (day in worked) HeatDay("w", "${format.weekday(day)}\nsaved") else HeatDay("", format.weekday(day))
        }
    }

    private fun due(standing: Standing): String {
        val left = standing.pace.daysLeft
        val time = if (left < 0) "${format.count(-left, "day")} over" else "${format.count(left, "day")} left"
        return "Due ${format.day(standing.project.deadline)}, $time."
    }

    private fun heading(standing: Standing) = listOfNotNull(due(standing), landing(standing.pace)).joinToString(" ")

    private fun dueLine(standing: Standing): String {
        val planned = "Planned for today: ${standing.pace.planned}%."
        return listOfNotNull(due(standing), planned, landing(standing.pace)).joinToString(" ")
    }

    private fun landing(pace: Pace): String? {
        val landsOn = pace.landsOn ?: return null
        val verdict =
            when {
                pace.daysLate > 0 -> "${format.count(pace.daysLate, "day")} late"
                pace.daysLate < 0 -> "${format.count(-pace.daysLate, "day")} early"
                else -> "right on the date"
            }
        return "Heading for ${format.day(landsOn)}, $verdict."
    }

    private companion object {
        const val FULL = 100
        const val DAYS_SHOWN = 60L
    }
}
