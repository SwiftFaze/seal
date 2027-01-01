package dev.seal.store

import dev.seal.domain.Commitment
import dev.seal.domain.Nudge
import dev.seal.domain.Outcome
import dev.seal.domain.SentNudge
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate

/** The weekly commitments and the nudges that were sent. */
@Repository
class JournalStore(
    private val jdbc: JdbcClient,
) {
    private fun commitment(rs: ResultSet) =
        Commitment(
            id = rs.getLong("id"),
            trackId = rs.id("track_id"),
            body = rs.getString("body"),
            createdAt = rs.time("created_at")!!,
            dueOn = rs.day("due_on")!!,
            outcome = rs.text("outcome")?.let(Outcome::valueOf),
        )

    fun commitments(): List<Commitment> = jdbc.list("SELECT * FROM commitments ORDER BY id DESC", row = ::commitment)

    fun open(): Commitment? =
        jdbc.list("SELECT * FROM commitments WHERE outcome IS NULL ORDER BY id DESC LIMIT 1", row = ::commitment).firstOrNull()

    fun commit(commitment: Commitment): Long =
        jdbc.insert(
            "INSERT INTO commitments (track_id, body, created_at, due_on) VALUES (?, ?, ?, ?) RETURNING id",
            commitment.trackId,
            commitment.body,
            commitment.createdAt,
            commitment.dueOn,
        )

    fun answer(
        id: Long,
        outcome: Outcome?,
    ) {
        jdbc.run("UPDATE commitments SET outcome = ? WHERE id = ?", outcome, id)
    }

    fun remove(id: Long) {
        jdbc.run("DELETE FROM commitments WHERE id = ?", id)
    }

    fun sent(since: LocalDate): List<SentNudge> =
        jdbc.list("SELECT day, subject FROM nudges WHERE day >= ?", since) { SentNudge(it.day("day")!!, it.getString("subject")) }

    fun record(
        day: LocalDate,
        nudge: Nudge,
    ) {
        jdbc.run("INSERT OR IGNORE INTO nudges (day, subject, message) VALUES (?, ?, ?)", day, nudge.subject, nudge.message)
    }
}
