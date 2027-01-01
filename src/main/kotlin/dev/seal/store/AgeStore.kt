package dev.seal.store

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/** When an Ableton project was begun and last saved. */
data class Age(
    val madeAt: LocalDateTime,
    val changedAt: LocalDateTime,
)

@Repository
class AgeStore(
    private val jdbc: JdbcClient,
) {
    /**
     * By track id, for tracks with an Ableton project. A project began with its folder or its first save, whichever is
     * earlier: a folder that was copied here is younger than its saves, and Live only keeps the last ten backups.
     */
    fun ofTracks(): Map<Long, Age> =
        jdbc
            .list(
                "SELECT t.id, MIN(w.at) AS made, t.last_saved_at AS changed FROM tracks t " +
                    "JOIN (SELECT track_id, saved_at AS at FROM saves UNION ALL SELECT track_id, created_at FROM track_folders) w " +
                    "ON w.track_id = t.id WHERE t.last_saved_at IS NOT NULL GROUP BY t.id",
            ) { it.getLong("id") to Age(it.time("made")!!, it.time("changed")!!) }
            .toMap()

    fun folderMade(
        path: String,
        at: LocalDateTime,
    ) {
        jdbc.run("UPDATE track_folders SET created_at = ? WHERE path = ? AND created_at IS NULL", at, path)
    }
}
