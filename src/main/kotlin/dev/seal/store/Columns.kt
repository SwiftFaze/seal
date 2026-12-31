package dev.seal.store

import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime

internal fun ResultSet.text(name: String): String? = getString(name)

internal fun ResultSet.id(name: String): Long? = getLong(name).takeUnless { wasNull() }

internal fun ResultSet.number(name: String): Double? = getDouble(name).takeUnless { wasNull() }

internal fun ResultSet.time(name: String): LocalDateTime? = getString(name)?.let(LocalDateTime::parse)

internal fun ResultSet.day(name: String): LocalDate? = getString(name)?.let(LocalDate::parse)
