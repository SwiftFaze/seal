package dev.seal.domain

import java.time.LocalDate

/** The window in front, and how long ago a key or the mouse was last touched. */
data class InFront(
    val program: String,
    val title: String,
    val idleSeconds: Long,
)

/** Seconds spent in Live on one day with one set open. */
data class LiveTime(
    val day: LocalDate,
    val setName: String,
    val seconds: Int,
)

/** Decides whether someone is working in Live, and on which set. */
object InLive {
    /** Listening to an idea takes no clicks, so a few minutes without one still count. */
    const val IDLE_SECONDS = 300L
    private val PROGRAM = Regex("""(^|[\\/])Ableton Live[^\\/]*$""", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("""^(.+?)\*?\s*(?:\[(.+)])?\*?\s+-\s+Ableton Live.*$""")

    fun working(front: InFront): Boolean = PROGRAM.containsMatchIn(front.program) && front.idleSeconds < IDLE_SECONDS

    /** "AB12* - Ableton Live 12 Suite" has AB12 open, "take 2 [AB12] - ..." a set of the project AB12. */
    fun setName(title: String): String? {
        val (set, project) = TITLE.find(title)?.destructured ?: return null
        return project.ifBlank { set }.trim()
    }
}
