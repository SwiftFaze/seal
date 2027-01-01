package dev.seal.store

import dev.seal.domain.LiveTime
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.LocalDate

@Repository
class LiveTimeStore(
    private val jdbc: JdbcClient,
) {
    fun add(time: LiveTime) {
        jdbc.run(
            "INSERT INTO live_time (day, set_name, seconds) VALUES (?, ?, ?) " +
                "ON CONFLICT (day, set_name) DO UPDATE SET seconds = seconds + excluded.seconds",
            time.day,
            time.setName,
            time.seconds,
        )
    }

    /** From [from] up to, but not on, [until]. */
    fun between(
        from: LocalDate,
        until: LocalDate,
    ): List<LiveTime> =
        jdbc.list("SELECT * FROM live_time WHERE day >= ? AND day < ? ORDER BY day", from, until) {
            LiveTime(it.day("day")!!, it.getString("set_name"), it.getInt("seconds"))
        }

    fun firstDay(): LocalDate? = jdbc.list("SELECT day FROM live_time ORDER BY day LIMIT 1") { it.day("day")!! }.firstOrNull()
}
