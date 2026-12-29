package dev.seal.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** [subject] says what a nudge is about, so the same one is not repeated too soon. */
data class Nudge(
    val subject: String,
    val message: String,
)

data class SentNudge(
    val day: LocalDate,
    val subject: String,
)

/** What a nudge can be about right now. */
data class Situation(
    val dueCommitment: Commitment?,
    val reopened: List<Track>,
    val focused: List<Track>,
    val behind: List<Pair<Project, Pace>>,
)

/** At most one nudge a day, the most pressing first, and none in the morning. */
object Nudging {
    private const val EVENING = 17
    private const val IDLE_DAYS = 7L
    private const val TRACK_REPEAT_DAYS = 3L
    private const val DEADLINE_REPEAT_DAYS = 7L

    fun pick(
        now: LocalDateTime,
        situation: Situation,
        sent: List<SentNudge>,
    ): Nudge? {
        val today = now.toLocalDate()
        if (now.hour < EVENING || sent.any { it.day == today }) return null
        return candidates(now, situation)
            .firstOrNull { (nudge, repeatAfter) ->
                sent.none { it.subject == nudge.subject && ChronoUnit.DAYS.between(it.day, today) < repeatAfter }
            }?.first
    }

    private fun candidates(
        now: LocalDateTime,
        situation: Situation,
    ): List<Pair<Nudge, Long>> =
        listOfNotNull(situation.dueCommitment?.let { checkIn(it) to 1L }) +
            situation.reopened.map { reopened(it) to TRACK_REPEAT_DAYS } +
            situation.focused.filter { idleDays(it, now) >= IDLE_DAYS }.map { idle(it, now) to TRACK_REPEAT_DAYS } +
            situation.behind.map { (project, pace) -> behind(project, pace) to DEADLINE_REPEAT_DAYS }

    private fun checkIn(commitment: Commitment) = Nudge("check-in", "You said: \"${commitment.body}\". Did you?")

    private fun reopened(track: Track) = Nudge("reopened-${track.id}", "You reopened ${track.name}. It was closed. What was wrong with it?")

    private fun idle(
        track: Track,
        now: LocalDateTime,
    ) = Nudge("idle-${track.id}", "${track.name} is in focus and hasn't been saved for ${idleDays(track, now)} days.")

    private fun behind(
        project: Project,
        pace: Pace,
    ): Nudge {
        val message =
            if (pace.daysLeft < 0) {
                "${project.name} was due ${-pace.daysLeft} days ago. It is at ${pace.actual}%."
            } else {
                "${project.name} is at ${pace.actual}%. To make the date it should be at ${pace.planned}%."
            }
        return Nudge("behind-${project.id}", message)
    }

    /** Whole days since the last save, or since the track came into focus if that is later. */
    fun idleDays(
        track: Track,
        now: LocalDateTime,
    ): Long {
        val last = listOfNotNull(track.lastSavedAt, track.focusedAt).maxOrNull() ?: return 0
        return ChronoUnit.DAYS.between(last, now)
    }
}
