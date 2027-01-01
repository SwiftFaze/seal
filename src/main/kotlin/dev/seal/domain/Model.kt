package dev.seal.domain

import java.time.LocalDate
import java.time.LocalDateTime

enum class ProjectKind(
    val label: String,
) {
    EP("EP"),
    SINGLE("Single"),
}

/** A release being worked on. A parked one keeps its tracks but leaves room for another of its kind. */
data class Project(
    val id: Long,
    val name: String,
    val kind: ProjectKind,
    val alias: String?,
    val startedOn: LocalDate,
    val deadline: LocalDate,
    val orderDone: Boolean,
    val artworkDone: Boolean,
    val coverId: Long?,
    val parked: Boolean,
    val releasedAt: LocalDateTime?,
    /** Where its end files are, once Seal has found them. */
    val releasePath: String? = null,
) {
    val active: Boolean get() = !parked && releasedAt == null
}

data class Section(
    val id: Long,
    val name: String,
    val done: Boolean,
    /** Where it starts in the track, in seconds. */
    val startsAt: Double? = null,
)

data class Track(
    val id: Long,
    val name: String,
    val alias: String?,
    val projectId: Long?,
    val position: Int,
    val focusedAt: LocalDateTime?,
    val lockedAt: LocalDateTime?,
    val lastSavedAt: LocalDateTime?,
    val stages: Set<Stage>,
    val sections: List<Section>,
    val leftClosedAt: LocalDateTime? = null,
) {
    val locked: Boolean get() = lockedAt != null
    val focused: Boolean get() = focusedAt != null

    /** Saved in Live after it was closed here, and not yet answered with "leave it closed". */
    val reopened: Boolean
        get() {
            val closed = listOfNotNull(lockedAt, leftClosedAt).takeIf { locked }?.max() ?: return false
            return lastSavedAt?.isAfter(closed) == true
        }
}

/** One exported WAV, copied into Seal's library so exporting over the file never loses it. */
data class Version(
    val id: Long,
    val trackId: Long?,
    val fileName: String,
    val exportedAt: LocalDateTime,
    val storedPath: String,
    val seconds: Double,
    val peaks: List<Int>,
    /** The end file it came out with. */
    val released: Boolean = false,
)

enum class NoteKind {
    NOTE,
    TODO,

    /** One of the few fixes that define the end of the Polish stage. */
    FIX,

    /** An idea for a closed track, kept for a next version instead of reopening it. */
    AFTER_RELEASE,
}

data class Note(
    val id: Long,
    val trackId: Long,
    val versionId: Long?,
    val kind: NoteKind,
    val atSeconds: Double?,
    /** The frequency it is about; only together with a moment. */
    val hertz: Double?,
    val body: String,
    val createdAt: LocalDateTime,
    val doneAt: LocalDateTime?,
) {
    val done: Boolean get() = doneAt != null
}

enum class EventKind(
    val label: String,
) {
    LOCKED("Locked"),
    UNLOCKED("Unlocked"),
    REOPENED("Reopened in Live"),
}

data class TrackEvent(
    val trackId: Long,
    val kind: EventKind,
    val at: LocalDateTime,
    val reason: String?,
)

enum class Outcome(
    val label: String,
) {
    DONE("Done"),
    PARTLY("Partly"),
    NO("No"),
}

data class Commitment(
    val id: Long,
    val trackId: Long?,
    val body: String,
    val createdAt: LocalDateTime,
    val dueOn: LocalDate,
    val outcome: Outcome?,
)

/** The image of a project, copied into Seal's library. */
data class Cover(
    val id: Long,
    val path: String,
    val mediaType: String,
)

/** A rule of Seal said no; [message] is shown to the user as is. */
class RuleBroken(
    override val message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
