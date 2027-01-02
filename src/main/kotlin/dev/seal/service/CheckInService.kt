package dev.seal.service

import dev.seal.domain.Commitment
import dev.seal.domain.Outcome
import dev.seal.domain.RuleBroken
import dev.seal.domain.Week
import dev.seal.store.JournalStore
import dev.seal.store.TrackStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** What the files say happened since a commitment was made. */
data class Evidence(
    val daysSaved: Int,
    val newVersions: Int,
)

/** One commitment at a time, answered for on Sunday. */
@Service
class CheckInService(
    private val journal: JournalStore,
    private val tracks: TrackStore,
    private val versions: VersionStore,
    private val clock: Clock,
) {
    fun open(): Commitment? = journal.open()

    fun due(): Commitment? = journal.open()?.takeIf { Week.isDue(it, LocalDate.now(clock)) }

    /** The last commitment, if it was answered this week and nothing has been promised since. */
    fun justAnswered(): Commitment? =
        journal
            .commitments()
            .firstOrNull()
            ?.takeIf { it.outcome != null && it.dueOn > LocalDate.now(clock).minusWeeks(1) }

    fun answered(): List<Commitment> = journal.commitments().filter { it.outcome != null }

    fun evidence(commitment: Commitment) =
        Evidence(
            tracks.sessionDaysSince(commitment.createdAt, commitment.trackId),
            versions.countSince(commitment.createdAt, commitment.trackId),
        )

    @Transactional
    fun commit(
        body: String,
        trackId: Long?,
    ) {
        if (journal.open() != null) throw RuleBroken("One commitment at a time. Answer for the current one first.")
        val now = LocalDateTime.now(clock)
        val track = trackId?.let(tracks::find)
        val promise = required(body, "Write what you'll finish this week.")
        journal.commit(Commitment(0, track?.id, promise, now, Week.nextCheckIn(now.toLocalDate()), null))
    }

    @Transactional
    fun answer(
        id: Long,
        outcome: Outcome,
    ) {
        val open = journal.open()
        if (open?.id != id) throw RuleBroken("That commitment was already answered.")
        // Finishing early is fine; giving up early is not a check-in.
        if (outcome != Outcome.DONE && !Week.isDue(open, LocalDate.now(clock))) throw RuleBroken("There's still time until Sunday.")
        journal.answer(id, outcome)
    }

    /** For one that shouldn't have been made: it is gone, and doesn't count as an answer. */
    @Transactional
    fun remove(id: Long) {
        if (journal.open()?.id != id) throw RuleBroken("That commitment was already answered.")
        journal.remove(id)
    }

    /** Takes back an answer given by accident. */
    @Transactional
    fun undo(id: Long) {
        if (justAnswered()?.id != id) throw RuleBroken("That answer can't be taken back any more.")
        journal.answer(id, null)
    }
}
