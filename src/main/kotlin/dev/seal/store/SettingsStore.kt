package dev.seal.store

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class SettingsStore(
    private val jdbc: JdbcClient,
) {
    fun get(key: String): String? = jdbc.list("SELECT value FROM settings WHERE key = ?", key) { it.getString("value") }.firstOrNull()

    fun set(
        key: String,
        value: String,
    ) {
        jdbc.run("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value", key, value)
    }

    /** Writes a consistent copy of the whole database to [path], which must not exist yet. */
    fun copyDatabaseTo(path: String) {
        jdbc.run("VACUUM INTO ?", path)
    }
}
