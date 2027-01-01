package dev.seal.store

import dev.seal.domain.Version
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime

/** An exported file as it was found on disk; the same path with another date or size is another version. */
data class Export(
    val path: String,
    val fileName: String,
    val size: Long,
    val exportedAt: LocalDateTime,
)

@Repository
class VersionStore(
    private val jdbc: JdbcClient,
) {
    private fun version(rs: ResultSet) =
        Version(
            id = rs.getLong("id"),
            trackId = rs.id("track_id"),
            fileName = rs.getString("file_name"),
            exportedAt = rs.time("exported_at")!!,
            storedPath = rs.getString("stored_path"),
            seconds = rs.getDouble("seconds"),
            peaks = rs.getString("peaks").split(',').mapNotNull { it.toIntOrNull() },
            released = rs.getBoolean("released"),
        )

    fun find(id: Long): Version? = jdbc.list("SELECT * FROM versions WHERE id = ?", id, row = ::version).firstOrNull()

    /** Newest first, but the end file of a released track before all others. */
    fun ofTrack(trackId: Long): List<Version> =
        jdbc.list("SELECT * FROM versions WHERE track_id = ? ORDER BY released DESC, exported_at DESC, id DESC", trackId, row = ::version)

    /** When each track was last exported. */
    fun lastExports(): Map<Long, LocalDateTime> =
        jdbc
            .list("SELECT track_id, MAX(exported_at) AS at FROM versions WHERE track_id IS NOT NULL GROUP BY track_id") {
                it.getLong("track_id") to it.time("at")!!
            }.toMap()

    fun unsorted(): List<Version> =
        jdbc.list("SELECT * FROM versions WHERE track_id IS NULL AND dismissed = 0 ORDER BY exported_at DESC, id DESC", row = ::version)

    fun known(export: Export): Boolean =
        jdbc
            .list(
                "SELECT id FROM versions WHERE source_path = ? AND size = ? AND exported_at = ?",
                export.path,
                export.size,
                export.exportedAt,
            ) { it.getLong("id") }
            .isNotEmpty()

    /** The track this exact file name was last given to, so sorting "take3.wav" once is enough. */
    fun trackOfFileName(fileName: String): Long? =
        jdbc
            .list(
                "SELECT track_id FROM versions WHERE lower(file_name) = lower(?) AND track_id IS NOT NULL ORDER BY id DESC LIMIT 1",
                fileName,
            ) { it.getLong("track_id") }
            .firstOrNull()

    fun insert(
        export: Export,
        version: Version,
    ): Long =
        jdbc.insert(
            "INSERT INTO versions (track_id, file_name, source_path, size, exported_at, stored_path, seconds, peaks, released) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            version.trackId,
            export.fileName,
            export.path,
            export.size,
            export.exportedAt,
            version.storedPath,
            version.seconds,
            version.peaks.joinToString(","),
            version.released,
        )

    /** Gives a version, and every unsorted one with the same file name, to a track. */
    fun assign(
        id: Long,
        trackId: Long,
    ) {
        jdbc.run(
            "UPDATE versions SET track_id = ?, dismissed = 0 WHERE id = ? OR (track_id IS NULL AND lower(file_name) = " +
                "(SELECT lower(file_name) FROM versions WHERE id = ?))",
            trackId,
            id,
            id,
        )
    }

    fun unassign(id: Long) {
        jdbc.run("UPDATE versions SET track_id = NULL, dismissed = 0 WHERE id = ?", id)
    }

    fun dismiss(id: Long) {
        jdbc.run("UPDATE versions SET dismissed = 1 WHERE id = ?", id)
    }

    /** From [from] up to, but not on, [until]. */
    fun countBetween(
        from: LocalDate,
        until: LocalDate,
    ): Int =
        jdbc
            .with("SELECT COUNT(*) FROM versions WHERE exported_at >= ? AND exported_at < ?", from, until)
            .query(Int::class.java)
            .single()

    fun countSince(
        since: LocalDateTime,
        trackId: Long?,
    ): Int =
        jdbc
            .with(
                "SELECT COUNT(*) FROM versions WHERE exported_at >= ? AND (? IS NULL OR track_id = ?)",
                since,
                trackId,
                trackId,
            ).query(Int::class.java)
            .single()
}
