package dev.seal.web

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

data class TrackView(
    val track: Track,
    val percent: Int,
    val cells: List<StageCell>,
    val now: String,
    val latest: Version?,
    /** The set was saved after the last export, so what plays is not what is in Live. */
    val stale: Boolean,
    val next: List<Note>,
) {
    val sectionsDone get() = track.sections.count { it.done }
}

/** A note's place on the waveform of the version it was written about. */
data class NotePin(
    val versionId: Long,
    val at: Double,
    val label: String,
    val done: Boolean,
    val style: String,
)

/** One column of a project's kanban; the last one, for closed tracks, has no stage. */
data class Column(
    val label: String,
    val stage: Stage?,
    val tracks: List<TrackView>,
)

data class ProjectView(
    val standing: Standing,
    val tracks: List<TrackView>,
    val paceLine: String,
) {
    val project get() = standing.project
    val percent get() = standing.percent
    val closed get() = tracks.count { it.track.locked }

    val columns: List<Column> get() {
        val (done, open) = tracks.partition { it.track.locked }
        val stages =
            Stage.of(project.kind).map { stage ->
                Column(stage.label, stage, open.filter { Progress.column(it.track, project.kind) == stage })
            }
        return stages + Column(if (project.kind == ProjectKind.EP) "Closed" else "Released", null, done)
    }
}

@Component
class Views(
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val format: Format,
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
            stale = isStale(track, latest),
            next = open.sortedBy { it.kind != NoteKind.FIX },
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

    fun pins(
        written: List<Note>,
        shown: Version?,
    ): List<NotePin> =
        written.filter { it.versionId != null && it.versionId == shown?.id }.mapNotNull { note ->
            note.atSeconds?.let { at ->
                val left = if (shown!!.seconds > 0) at * FULL / shown.seconds else 0.0
                NotePin(shown.id, at, "${format.length(at)} ${note.body}", note.done, "left:$left%")
            }
        }

    fun project(standing: Standing) =
        ProjectView(standing, standing.tracks.map { track(it, standing.project.kind) }, paceLine(standing.pace))

    private fun paceLine(pace: Pace): String {
        val left = if (pace.daysLeft < 0) "${format.count(-pace.daysLeft, "day")} over" else "${format.count(pace.daysLeft, "day")} left"
        val steady = "$left. A steady pace would be at ${pace.planned}% today."
        val landsOn = pace.landsOn ?: return steady
        val verdict =
            when {
                pace.daysLate > 0 -> "${format.count(pace.daysLate, "day")} late"
                pace.daysLate < 0 -> "${format.count(-pace.daysLate, "day")} early"
                else -> "right on the date"
            }
        return "$steady At the pace so far it lands on ${format.day(landsOn)}, $verdict."
    }

    private companion object {
        const val FULL = 100
    }
}
