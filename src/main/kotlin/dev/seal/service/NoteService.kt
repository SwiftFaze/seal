package dev.seal.service

import dev.seal.domain.Note
import dev.seal.domain.NoteKind
import dev.seal.domain.RuleBroken
import dev.seal.store.NoteStore
import dev.seal.store.VersionStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/** The point in a recording a note is about, and the frequency if it is about one. */
data class Moment(
    val versionId: Long? = null,
    val seconds: Double? = null,
    val hertz: Double? = null,
)

@Service
class NoteService(
    private val trackService: TrackService,
    private val versions: VersionStore,
    private val notes: NoteStore,
    private val clock: Clock,
) {
    @Transactional
    fun add(
        id: Long,
        kind: NoteKind,
        body: String,
        moment: Moment = Moment(),
    ) {
        val track = if (kind == NoteKind.AFTER_RELEASE) trackService.get(id) else trackService.open(id)
        if (kind == NoteKind.FIX && notes.ofTrack(id).count { it.kind == NoteKind.FIX } >= MAX_FIXES) {
            throw RuleBroken("Polish ends at $MAX_FIXES fixes. Take one off the list if this one matters more.")
        }
        val version = moment.versionId?.let(versions::find)?.takeIf { it.trackId == track.id }
        val at = moment.seconds?.takeIf { version != null && it >= 0 && it <= version.seconds }
        val hertz = moment.hertz?.takeIf { at != null && it in AUDIBLE }
        val text = required(body, "Write something first.")
        notes.insert(Note(0, track.id, version?.id, kind, at, hertz, text, LocalDateTime.now(clock), null))
    }

    @Transactional
    fun setDone(
        id: Long,
        noteId: Long,
        done: Boolean,
    ) = notes.setDone(note(id, noteId).id, if (done) LocalDateTime.now(clock) else null)

    @Transactional
    fun setKind(
        id: Long,
        noteId: Long,
        kind: NoteKind,
    ) {
        if (kind == NoteKind.FIX) throw RuleBroken("Write a fix on the polish list instead.")
        if (kind != NoteKind.AFTER_RELEASE) trackService.open(id)
        notes.setKind(note(id, noteId).id, kind)
    }

    @Transactional
    fun delete(
        id: Long,
        noteId: Long,
    ) = notes.delete(note(id, noteId).id)

    private fun note(
        trackId: Long,
        noteId: Long,
    ): Note = notes.find(noteId)?.takeIf { it.trackId == trackId } ?: throw RuleBroken("That note isn't here any more.")

    companion object {
        const val MAX_FIXES = 5
        private val AUDIBLE = 10.0..24_000.0
    }
}
