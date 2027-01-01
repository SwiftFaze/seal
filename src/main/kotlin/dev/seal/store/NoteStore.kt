package dev.seal.store

import dev.seal.domain.Note
import dev.seal.domain.NoteKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime

@Repository
class NoteStore(
    private val jdbc: JdbcClient,
) {
    private fun note(rs: ResultSet) =
        Note(
            id = rs.getLong("id"),
            trackId = rs.getLong("track_id"),
            versionId = rs.id("version_id"),
            kind = NoteKind.valueOf(rs.getString("kind")),
            atSeconds = rs.getDouble("at_seconds").takeUnless { rs.wasNull() },
            hertz = rs.getDouble("hertz").takeUnless { rs.wasNull() },
            body = rs.getString("body"),
            createdAt = rs.time("created_at")!!,
            doneAt = rs.time("done_at"),
        )

    fun find(id: Long): Note? = jdbc.list("SELECT * FROM notes WHERE id = ?", id, row = ::note).firstOrNull()

    fun ofTrack(trackId: Long): List<Note> =
        jdbc.list("SELECT * FROM notes WHERE track_id = ? ORDER BY at_seconds IS NULL, at_seconds, id", trackId, row = ::note)

    /** From [from] up to, but not on, [until]. */
    fun countDoneBetween(
        from: LocalDate,
        until: LocalDate,
    ): Int =
        jdbc
            .with("SELECT COUNT(*) FROM notes WHERE kind IN ('TODO', 'FIX') AND done_at >= ? AND done_at < ?", from, until)
            .query(Int::class.java)
            .single()

    fun insert(note: Note): Long =
        jdbc.insert(
            "INSERT INTO notes (track_id, version_id, kind, at_seconds, hertz, body, created_at) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
            note.trackId,
            note.versionId,
            note.kind,
            note.atSeconds,
            note.hertz,
            note.body,
            note.createdAt,
        )

    fun setKind(
        id: Long,
        kind: NoteKind,
    ) {
        jdbc.run("UPDATE notes SET kind = ?, done_at = NULL WHERE id = ?", kind, id)
    }

    fun setDone(
        id: Long,
        at: LocalDateTime?,
    ) {
        jdbc.run("UPDATE notes SET done_at = ? WHERE id = ?", at, id)
    }

    fun delete(id: Long) {
        jdbc.run("DELETE FROM notes WHERE id = ?", id)
    }

    /** Closing a track leaves no loose ends: what was still to do becomes an idea for a next version. */
    fun shelveOpenTodos(trackId: Long) {
        jdbc.run("UPDATE notes SET kind = 'AFTER_RELEASE' WHERE track_id = ? AND kind = 'TODO' AND done_at IS NULL", trackId)
    }
}
