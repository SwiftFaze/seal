package dev.seal.web

import dev.seal.service.Diary
import dev.seal.service.Span
import dev.seal.service.TrackWork
import dev.seal.store.TrackStore
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A day in a row or calendar of them; [level] is its shade. */
data class HeatDay(
    val level: String,
    val tip: String,
)

/** Where a month starts under the calendar. */
data class HeatMonth(
    val name: String,
    val week: Int,
)

/** A track, and its share of the work next to the one with the most. */
data class MostWorked(
    val trackId: Long,
    val name: String,
    val width: Int,
    val value: String,
    val tip: String,
)

/** Days and months of work, ready to be drawn, each with what it says when the pointer is on it. */
@Component
class Calendar(
    private val diary: Diary,
    private val tracks: TrackStore,
    private val format: Format,
    private val clock: Clock,
) {
    /** What was done on each day there was work: how long in Live, and on which tracks. */
    fun tips(span: Span): Map<LocalDate, String> {
        val names = tracks.all().associate { it.id to it.name }
        val work = diary.perDay(span)
        val seconds = diary.secondsPerDay(span)
        return (work.keys + seconds.keys).associateWith { day ->
            val on = work[day].orEmpty().sortedByDescending { it.seconds }
            val lines = on.take(TRACKS).map { line(names[it.trackId].orEmpty(), it.seconds) }
            val more = if (on.size > TRACKS) listOf("and ${on.size - TRACKS} more") else emptyList()
            val whole = line(format.weekday(day), seconds[day] ?: 0)
            (listOf(whole) + lines + more).joinToString("\n")
        }
    }

    private fun line(
        what: String,
        seconds: Int,
    ) = if (seconds >= MINUTE) "$what, ${format.duration(seconds)}" else what

    /** How many days of its first week belong to the year before. */
    fun lead(span: Span) = span.first.dayOfWeek.value - 1

    fun weeks(span: Span) = (lead(span) + span.last.dayOfYear + DAYS - 1) / DAYS

    fun monthNames(span: Span) =
        Month.entries.map { HeatMonth(short(it), (lead(span) + span.first.withMonth(it.value).dayOfYear - 1) / DAYS + 1) }

    fun days(
        span: Span,
        measured: Boolean,
    ): List<HeatDay> {
        val worked = diary.daysWorked(span)
        val seconds = diary.secondsPerDay(span)
        val tips = tips(span)
        return span.first
            .datesUntil(span.until)
            .toList()
            .map { HeatDay(level(it, it in worked, seconds[it] ?: 0, measured), tips[it] ?: format.weekday(it)) }
    }

    private fun level(
        day: LocalDate,
        worked: Boolean,
        seconds: Int,
        measured: Boolean,
    ): String =
        when {
            day > LocalDate.now(clock) -> "later"
            !worked -> ""
            !measured || seconds >= LONG_DAY -> "c"
            seconds >= HOUR -> "b"
            else -> "a"
        }

    fun months(
        span: Span,
        measured: Boolean,
    ): List<Column> {
        val perMonth =
            if (measured) {
                diary
                    .secondsPerDay(span)
                    .entries
                    .groupingBy { it.key.month }
                    .fold(0) { sum, (_, seconds) -> sum + seconds }
            } else {
                diary.daysWorked(span).groupingBy { it.month }.eachCount()
            }
        val most = perMonth.values.maxOrNull() ?: 0
        val days = diary.daysWorked(span).groupingBy { it.month }.eachCount()
        return Month.entries.map {
            val value = perMonth[it] ?: 0
            val name = "${it.getDisplayName(TextStyle.FULL, Locale.UK)} ${span.first.year}"
            val worked = "${format.count(days[it] ?: 0, "day")} worked"
            val tip = (if (measured) line(name, value) else name) + "\n$worked"
            Column(short(it), if (measured) hours(value) else shown(value), Column.height(value, most), tip)
        }
    }

    private fun hours(seconds: Int) = if (seconds in 1..<HOUR) "<1" else shown((seconds.toDouble() / HOUR).roundToInt())

    private fun shown(number: Int) = if (number == 0) "" else "$number"

    fun most(
        span: Span,
        measured: Boolean,
    ): List<MostWorked> {
        val of = { work: TrackWork -> if (measured) work.seconds else work.days }
        val top =
            diary
                .perTrack(span)
                .filter { of(it) > 0 }
                .sortedByDescending(of)
                .take(TOP)
        return top.mapNotNull { work ->
            val track = tracks.find(work.trackId) ?: return@mapNotNull null
            val value = if (measured) format.duration(work.seconds) else format.count(work.days, "day")
            val saved = if (work.days > 0) "\nsaved on ${format.count(work.days, "day")}" else ""
            val tip = line(track.name, work.seconds) + saved
            MostWorked(track.id, track.name, of(work) * FULL / of(top.first()), value, tip)
        }
    }

    private fun short(month: Month) = month.getDisplayName(TextStyle.SHORT, Locale.UK).take(3)

    private companion object {
        const val DAYS = 7
        const val MINUTE = 60
        const val HOUR = 3600
        const val LONG_DAY = 9000
        const val TOP = 5
        const val TRACKS = 4
        const val FULL = 100
    }
}
