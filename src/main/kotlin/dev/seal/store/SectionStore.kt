package dev.seal.store

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/** The parts of a track's arrangement; they are read together with their track. */
@Repository
class SectionStore(
    private val jdbc: JdbcClient,
) {
    fun add(
        trackId: Long,
        name: String,
    ) {
        jdbc.run(
            "INSERT INTO track_sections (track_id, name, position) " +
                "SELECT ?, ?, COALESCE(MAX(position), 0) + 1 FROM track_sections WHERE track_id = ?",
            trackId,
            name,
            trackId,
        )
    }

    fun setDone(
        trackId: Long,
        sectionId: Long,
        done: Boolean,
    ) {
        jdbc.run("UPDATE track_sections SET done = ? WHERE id = ? AND track_id = ?", done, sectionId, trackId)
    }

    fun setStart(
        trackId: Long,
        sectionId: Long,
        at: Double?,
    ) {
        jdbc.run("UPDATE track_sections SET starts_at = ? WHERE id = ? AND track_id = ?", at, sectionId, trackId)
    }

    fun delete(
        trackId: Long,
        sectionId: Long,
    ) {
        jdbc.run("DELETE FROM track_sections WHERE id = ? AND track_id = ?", sectionId, trackId)
    }
}
