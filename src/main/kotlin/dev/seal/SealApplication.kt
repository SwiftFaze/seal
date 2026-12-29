package dev.seal

import dev.seal.service.Tray
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Clock

@SpringBootApplication
@EnableScheduling
class SealApplication {
    @Bean
    fun clock(): Clock = Clock.systemDefaultZone()

    /** With `--open` (its shortcut) Seal opens its page; started with Windows it only waits in the notification area. */
    @Bean
    fun openOnStart(
        tray: Tray,
        @Value("\${server.port}") port: Int,
    ) = ApplicationRunner { args: ApplicationArguments ->
        tray.show()
        if (args.containsOption("open")) Tray.browse(port)
    }
}

private const val DEFAULT_PORT = 4747
private const val PROBE_MS = 500

private fun alreadyRunning(port: Int): Boolean =
    runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), PROBE_MS) } }.isSuccess

fun main(args: Array<String>) {
    val port = args.firstOrNull { it.startsWith("--server.port=") }?.substringAfter('=')?.toIntOrNull() ?: DEFAULT_PORT
    if (alreadyRunning(port)) {
        if ("--open" in args) Tray.browse(port)
        return
    }
    SpringApplicationBuilder(SealApplication::class.java).headless(false).run(*args)
}
