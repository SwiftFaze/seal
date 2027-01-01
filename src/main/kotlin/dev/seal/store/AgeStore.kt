package dev.seal.store

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/** When something was first and last worked on, as far as its files tell. */
data class Age(
    val madeAt: LocalDateTime,
    val changedAt: LocalDateTime,
)

@Repository
class AgeStore(
    private val jdbc: JdbcClient,
) {
    /** By track id. Saves and exports count; only a track with neither goes by the day it was added to Seal. */
    fun ofTracks(): Map<Long, Age> =
        jdbc
            .list(
                "SELECT t.id, COALESCE(MIN(w.at), t.created_at) AS made, COALESCE(MAX(w.at), t.created_at) AS changed FROM tracks t " +
                    "LEFT JOIN (SELECT track_id, saved_at AS at FROM saves UNION ALL SELECT track_id, exported_at FROM versions) w " +
                    "ON w.track_id = t.id GROUP BY t.id",
            ) { it.getLong("id") to Age(it.time("made")!!, it.time("changed")!!) }
            .toMap()
}
