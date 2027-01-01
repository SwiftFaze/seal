package dev.seal.store

import dev.seal.domain.EventKind
import dev.seal.domain.Section
import dev.seal.domain.Stage
import dev.seal.domain.Track
import dev.seal.domain.TrackEvent
import dev.seal.domain.TrackName
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime

data class Folder(
    val path: String,
    val name: String,
    val trackId: Long,
)

/** A day a track was saved on. */
data class Session(
    val trackId: Long,
    val day: LocalDate,
)

@Repository
class TrackStore(
    private val jdbc: JdbcClient,
) {
    fun all(): List<Track> = complete(jdbc.list("SELECT * FROM tracks ORDER BY last_saved_at DESC, id", row = ::track))

    fun find(id: Long): Track? = complete(jdbc.list("SELECT * FROM tracks WHERE id = ?", id, row = ::track)).firstOrNull()

    fun ofProject(projectId: Long): List<Track> =
        complete(jdbc.list("SELECT * FROM tracks WHERE project_id = ? ORDER BY position, id", projectId, row = ::track))

    private fun track(rs: ResultSet): Track =
        Track(
            id = rs.getLong("id"),
            name = rs.getString("name"),
            alias = rs.text("alias"),
            projectId = rs.id("project_id"),
            position = rs.getInt("position"),
            focusedAt = rs.time("focused_at"),
            lockedAt = rs.time("locked_at"),
            lastSavedAt = rs.time("last_saved_at"),
            stages = emptySet(),
            sections = emptyList(),
            leftClosedAt = rs.time("left_closed_at"),
        )

    /** Adds stages and sections once the tracks are read, because the one connection cannot run nested queries. */
    private fun complete(tracks: List<Track>): List<Track> {
        val stages =
            jdbc
                .list("SELECT track_id, stage FROM track_stages") { it.getLong("track_id") to Stage.valueOf(it.getString("stage")) }
                .groupBy({ it.first }, { it.second })
        val sections =
            jdbc
                .list("SELECT * FROM track_sections ORDER BY position, id") {
                    it.getLong("track_id") to Section(it.getLong("id"), it.getString("name"), it.getBoolean("done"), it.number("starts_at"))
                }.groupBy({ it.first }, { it.second })
        return tracks.map { it.copy(stages = stages[it.id].orEmpty().toSet(), sections = sections[it.id].orEmpty()) }
    }

    fun insert(
        name: String,
        now: LocalDateTime,
    ): Long = jdbc.insert("INSERT INTO tracks (name, created_at) VALUES (?, ?) RETURNING id", name, now)

    fun describe(
        id: Long,
        name: String,
        alias: String?,
    ) {
        jdbc.run("UPDATE tracks SET name = ?, alias = ? WHERE id = ?", name, alias, id)
    }

    fun place(
        id: Long,
        projectId: Long?,
        position: Int,
    ) {
        jdbc.run("UPDATE tracks SET project_id = ?, position = ? WHERE id = ?", projectId, position, id)
    }

    fun focus(
        id: Long,
        at: LocalDateTime?,
    ) {
        jdbc.run("UPDATE tracks SET focused_at = ? WHERE id = ?", at, id)
    }

    fun lock(
        id: Long,
        at: LocalDateTime?,
    ) {
        jdbc.run("UPDATE tracks SET locked_at = ? WHERE id = ?", at, id)
    }

    fun leaveClosed(
        id: Long,
        at: LocalDateTime,
    ) {
        jdbc.run("UPDATE tracks SET left_closed_at = ? WHERE id = ?", at, id)
    }

    fun delete(id: Long) {
        jdbc.run("DELETE FROM tracks WHERE id = ?", id)
    }

    fun setStage(
        id: Long,
        stage: Stage,
        done: Boolean,
    ) {
        jdbc.run(
            if (done) {
                "INSERT OR IGNORE INTO track_stages (track_id, stage) VALUES (?, ?)"
            } else {
                "DELETE FROM track_stages WHERE track_id = ? AND stage = ?"
            },
            id,
            stage,
        )
    }

    // ---- Ableton folders and saves

    fun folders(): List<Folder> =
        jdbc.list("SELECT * FROM track_folders") { Folder(it.getString("path"), it.getString("name"), it.getLong("track_id")) }

    fun addFolder(folder: Folder) {
        jdbc.run("INSERT INTO track_folders (path, name, track_id) VALUES (?, ?, ?)", folder.path, folder.name, folder.trackId)
    }

    fun moveFolder(
        from: String,
        to: String,
    ) {
        jdbc.run("UPDATE track_folders SET path = ? WHERE path = ?", to, from)
    }

    fun folderMade(
        path: String,
        at: LocalDateTime,
    ) {
        jdbc.run("UPDATE track_folders SET created_at = ? WHERE path = ? AND created_at IS NULL", at, path)
    }

    fun names(): List<TrackName> =
        jdbc.list("SELECT id AS track_id, name FROM tracks UNION SELECT track_id, name FROM track_folders") {
            TrackName(it.getLong("track_id"), it.getString("name"))
        }

    fun addSaves(
        trackId: Long,
        times: Collection<LocalDateTime>,
    ) {
        times.forEach { jdbc.run("INSERT OR IGNORE INTO saves (track_id, saved_at) VALUES (?, ?)", trackId, it) }
        refreshLastSave(trackId)
    }

    private fun refreshLastSave(trackId: Long) {
        jdbc.run("UPDATE tracks SET last_saved_at = (SELECT MAX(saved_at) FROM saves WHERE track_id = ?) WHERE id = ?", trackId, trackId)
    }

    /** The days a track was saved on, newest first: its working sessions. */
    fun sessionDays(trackId: Long): List<LocalDate> =
        jdbc.list("SELECT DISTINCT substr(saved_at, 1, 10) AS day FROM saves WHERE track_id = ? ORDER BY day DESC", trackId) {
            LocalDate.parse(it.getString("day"))
        }

    /** The days anything was saved on, newest first. */
    fun sessionDays(): List<LocalDate> =
        jdbc.list("SELECT DISTINCT substr(saved_at, 1, 10) AS day FROM saves ORDER BY day DESC") { LocalDate.parse(it.getString("day")) }

    /** From [from] up to, but not on, [until]. */
    fun sessions(
        from: LocalDate,
        until: LocalDate,
    ): List<Session> =
        jdbc.list(
            "SELECT DISTINCT track_id, substr(saved_at, 1, 10) AS day FROM saves WHERE saved_at >= ? AND saved_at < ?",
            from,
            until,
        ) { Session(it.getLong("track_id"), it.day("day")!!) }

    fun sessionDaysSince(
        since: LocalDateTime,
        trackId: Long?,
    ): Int =
        jdbc
            .with(
                "SELECT COUNT(DISTINCT substr(saved_at, 1, 10)) FROM saves WHERE saved_at >= ? AND (? IS NULL OR track_id = ?)",
                since,
                trackId,
                trackId,
            ).query(Int::class.java)
            .single()

    // ---- What happened to a closed track

    fun addEvent(event: TrackEvent) {
        jdbc.run(
            "INSERT INTO track_events (track_id, kind, at, reason) VALUES (?, ?, ?, ?)",
            event.trackId,
            event.kind,
            event.at,
            event.reason,
        )
    }

    fun events(trackId: Long): List<TrackEvent> =
        jdbc.list("SELECT * FROM track_events WHERE track_id = ? ORDER BY at DESC, id DESC", trackId) {
            TrackEvent(it.getLong("track_id"), EventKind.valueOf(it.getString("kind")), it.time("at")!!, it.text("reason"))
        }

    /** Points everything [from] owns at [into], then removes it. */
    fun merge(
        from: Long,
        into: Long,
    ) {
        jdbc.run("UPDATE track_folders SET track_id = ? WHERE track_id = ?", into, from)
        jdbc.run("INSERT OR IGNORE INTO saves (track_id, saved_at) SELECT ?, saved_at FROM saves WHERE track_id = ?", into, from)
        listOf("versions", "notes", "track_events", "commitments").forEach {
            jdbc.run("UPDATE $it SET track_id = ? WHERE track_id = ?", into, from)
        }
        delete(from)
        refreshLastSave(into)
    }
}
