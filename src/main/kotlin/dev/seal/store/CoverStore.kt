package dev.seal.store

import dev.seal.domain.Cover
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/** Covers live in `board_items`, which is named after the inspiration board Seal once had. */
@Repository
class CoverStore(
    private val jdbc: JdbcClient,
) {
    fun find(id: Long): Cover? =
        jdbc
            .list("SELECT * FROM board_items WHERE id = ? AND kind = 'IMAGE'", id) {
                Cover(it.getLong("id"), it.getString("stored_path"), it.getString("media_type"))
            }.firstOrNull()

    fun insert(
        path: String,
        mediaType: String,
        projectId: Long,
        now: LocalDateTime,
    ): Long =
        jdbc.insert(
            "INSERT INTO board_items (kind, title, stored_path, media_type, cover, project_id, created_at) " +
                "VALUES ('IMAGE', 'Cover', ?, ?, 1, ?, ?) RETURNING id",
            path,
            mediaType,
            projectId,
            now,
        )

    fun delete(id: Long) {
        jdbc.run("DELETE FROM board_items WHERE id = ?", id)
    }
}
