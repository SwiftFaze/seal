package dev.seal.domain

/** What the pages need to draw a track. */
object Drawing {
    private const val POINTS = 220

    /** Even a sketch of an intro has to be wide enough to see. */
    private const val LEAST = 0.05

    /** [peaks] in fewer points, each the loudest of its stretch. */
    fun outline(
        peaks: List<Int>,
        points: Int = POINTS,
    ): List<Int> {
        if (peaks.size <= points) return peaks
        return List(points) { i -> peaks.subList(i * peaks.size / points, (i + 1) * peaks.size / points).max() }
    }

    /**
     * How much of an export of [seconds] is written, from 0 to 1: up to the section after the last one that is done.
     * Seal only knows this once the section times are set, so until then the whole export counts.
     */
    fun written(
        track: Track,
        seconds: Double,
    ): Double {
        if (track.locked || seconds <= 0 || track.sections.all { it.done }) return 1.0
        val next = (track.sections.indexOfLast { it.done } + 1).coerceAtLeast(1)
        val start = track.sections.getOrNull(next)?.startsAt ?: return 1.0
        return (start / seconds).coerceIn(LEAST, 1.0)
    }
}
