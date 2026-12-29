package dev.seal.store

import dev.seal.domain.BoardItem
import dev.seal.domain.BoardKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDateTime

@Repository
class BoardStore(
    private val jdbc: JdbcClient,
) {
    private fun item(rs: ResultSet) =
        BoardItem(
            id = rs.getLong("id"),
            kind = BoardKind.valueOf(rs.getString("kind")),
            title = rs.getString("title"),
            url = rs.text("url"),
            storedPath = rs.text("stored_path"),
            mediaType = rs.text("media_type"),
            cover = rs.getBoolean("cover"),
            trackId = rs.id("track_id"),
            projectId = rs.id("project_id"),
        )

    fun all(): List<BoardItem> = jdbc.list("SELECT * FROM board_items ORDER BY id DESC", row = ::item)

    fun find(id: Long): BoardItem? = jdbc.list("SELECT * FROM board_items WHERE id = ?", id, row = ::item).firstOrNull()

    fun insert(
        item: BoardItem,
        now: LocalDateTime,
    ): Long =
        jdbc.insert(
            "INSERT INTO board_items (kind, title, url, stored_path, media_type, cover, track_id, project_id, created_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            item.kind,
            item.title,
            item.url,
            item.storedPath,
            item.mediaType,
            item.cover,
            item.trackId,
            item.projectId,
            now,
        )

    fun update(item: BoardItem) {
        jdbc.run(
            "UPDATE board_items SET title = ?, cover = ?, track_id = ?, project_id = ? WHERE id = ?",
            item.title,
            item.cover,
            item.trackId,
            item.projectId,
            item.id,
        )
    }

    fun delete(id: Long) {
        jdbc.run("DELETE FROM board_items WHERE id = ?", id)
    }
}
