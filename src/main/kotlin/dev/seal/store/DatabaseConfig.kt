package dev.seal.store

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.nio.file.Files
import java.nio.file.Path
import javax.sql.DataSource

@Configuration
class DatabaseConfig {
    @Bean(destroyMethod = "close")
    fun dataSource(
        @Value("\${seal.data}") data: String,
    ): DataSource {
        val folder = Files.createDirectories(Path.of(data).toAbsolutePath())
        val config =
            HikariConfig().apply {
                jdbcUrl = "jdbc:sqlite:${folder.resolve("seal.db")}?foreign_keys=on"
                // SQLite allows one writer; a single connection avoids "database is locked".
                maximumPoolSize = 1
            }
        return HikariDataSource(config)
    }
}
