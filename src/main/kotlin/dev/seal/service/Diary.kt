package dev.seal.service

import dev.seal.domain.LiveTime
import dev.seal.domain.Matching
import dev.seal.domain.TrackName
import dev.seal.store.LiveTimeStore
import dev.seal.store.TrackStore
import org.springframework.stereotype.Service
import java.time.LocalDate

/** A stretch of days, its last one included. */
data class Span(
    val first: LocalDate,
    val last: LocalDate,
) {
    val until: LocalDate get() = last.plusDays(1)
}

/** What was done on one track: the time in Live, and the days it was saved on. */
data class TrackWork(
    val trackId: Long,
    val seconds: Int,
    val days: Int,
)

/** When there was work on music, from the time in Live and, for before that was measured, from the saves. */
@Service
class Diary(
    private val tracks: TrackStore,
    private val times: LiveTimeStore,
) {
    /** The first day that time was measured on. */
    fun measuredSince(): LocalDate? = times.firstDay()

    fun firstSave(): LocalDate? = tracks.sessionDays().lastOrNull()

    fun secondsPerDay(span: Span): Map<LocalDate, Int> =
        times.between(span.first, span.until).groupingBy { it.day }.fold(0) { sum, time -> sum + time.seconds }

    /** Opening a set to look at it is not a day of work; saving one is. */
    fun daysWorked(span: Span): Set<LocalDate> {
        val saved = tracks.sessions(span.first, span.until).map { it.day }
        return saved.toSet() + secondsPerDay(span).filterValues { it >= ENOUGH_SECONDS }.keys
    }

    /** The tracks of each day that were saved or open in Live. */
    fun perDay(span: Span): Map<LocalDate, List<TrackWork>> {
        val saved = tracks.sessions(span.first, span.until).groupBy({ it.day }, { it.trackId })
        val names = tracks.names()
        val open = times.between(span.first, span.until).groupBy { it.day }.mapValues { secondsPerTrack(it.value, names) }
        return (saved.keys + open.keys).associateWith { day ->
            val seconds = open[day].orEmpty()
            val onDay = saved[day].orEmpty().toSet()
            (seconds.keys + onDay).map { TrackWork(it, seconds[it] ?: 0, if (it in onDay) 1 else 0) }
        }
    }

    fun perTrack(span: Span): List<TrackWork> {
        val seconds = secondsPerTrack(times.between(span.first, span.until))
        val days = tracks.sessions(span.first, span.until).groupingBy { it.trackId }.eachCount()
        return (seconds.keys + days.keys).map { TrackWork(it, seconds[it] ?: 0, days[it] ?: 0) }
    }

    fun secondsOn(trackId: Long): Int = secondsPerTrack(times.between(LocalDate.EPOCH, FAR)).getOrDefault(trackId, 0)

    /** A set is matched when it is read, so time on a track that Seal only finds later still counts for it. */
    private fun secondsPerTrack(
        all: List<LiveTime>,
        names: List<TrackName> = tracks.names(),
    ): Map<Long, Int> =
        all
            .groupBy { it.setName }
            .mapNotNull { (set, of) -> Matching.trackOf("$set.als", names)?.let { it to of.sumOf(LiveTime::seconds) } }
            .groupingBy { it.first }
            .fold(0) { sum, (_, seconds) -> sum + seconds }

    private companion object {
        const val ENOUGH_SECONDS = 300
        val FAR: LocalDate = LocalDate.of(9999, 1, 1)
    }
}
