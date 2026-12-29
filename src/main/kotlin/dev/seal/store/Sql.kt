package dev.seal.store

import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Whole seconds: what files carry, and what keeps ISO text sortable. */
internal fun LocalDateTime.toSeconds(): LocalDateTime = truncatedTo(ChronoUnit.SECONDS)

private fun toColumn(value: Any?): Any? =
    when (value) {
        is LocalDateTime -> value.toSeconds().toString()
        is LocalDate -> value.toString()
        is Enum<*> -> value.name
        is Boolean -> if (value) 1 else 0
        else -> value
    }

internal fun JdbcClient.with(
    sql: String,
    vararg args: Any?,
): JdbcClient.StatementSpec = sql(sql).params(args.map(::toColumn))

internal fun JdbcClient.run(
    sql: String,
    vararg args: Any?,
): Int = with(sql, *args).update()

/** Runs an `INSERT ... RETURNING id`. */
internal fun JdbcClient.insert(
    sql: String,
    vararg args: Any?,
): Long = with(sql, *args).query(Long::class.java).single()

internal fun <T : Any> JdbcClient.list(
    sql: String,
    vararg args: Any?,
    row: (ResultSet) -> T,
): List<T> = with(sql, *args).query { rs, _ -> row(rs) }.list()

internal fun ResultSet.text(name: String): String? = getString(name)

internal fun ResultSet.id(name: String): Long? = getLong(name).takeUnless { wasNull() }

internal fun ResultSet.time(name: String): LocalDateTime? = getString(name)?.let(LocalDateTime::parse)

internal fun ResultSet.day(name: String): LocalDate? = getString(name)?.let(LocalDate::parse)
