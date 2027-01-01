package dev.seal

import dev.seal.domain.InFront
import dev.seal.domain.Nudge
import dev.seal.domain.wav
import dev.seal.service.Notifier
import dev.seal.service.ScanService
import dev.seal.service.Screen
import dev.seal.service.SettingsService
import dev.seal.store.TrackStore
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/** A clock the tests can turn. */
class TestClock : Clock() {
    var time: LocalDateTime = START

    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId) = this

    override fun instant(): Instant = time.atZone(zone).toInstant()

    companion object {
        /** A Wednesday. */
        val START: LocalDateTime = LocalDateTime.parse("2027-01-06T18:00:00")
    }
}

class FakeScreen : Screen {
    var front: InFront? = null

    override fun inFront() = front
}

class Heard : Notifier {
    val nudges = mutableListOf<Nudge>()

    override fun notify(nudge: Nudge) = nudges.add(nudge)
}

@TestConfiguration
class TestBeans {
    @Bean
    @Primary
    fun testClock() = TestClock()

    @Bean
    @Primary
    fun heard() = Heard()

    @Bean
    @Primary
    fun fakeScreen() = FakeScreen()
}

/** The whole app on a scratch database and scratch music folders, driven through its pages. */
@SpringBootTest(properties = ["seal.tray=false", "seal.rounds=false"])
@AutoConfigureMockMvc
@Import(TestBeans::class)
abstract class SealTest {
    @Autowired
    lateinit var mvc: MockMvc

    @Autowired
    lateinit var clock: TestClock

    @Autowired
    lateinit var heard: Heard

    @Autowired
    lateinit var screen: FakeScreen

    @Autowired
    lateinit var settings: SettingsService

    @Autowired
    lateinit var scan: ScanService

    @Autowired
    lateinit var tracks: TrackStore

    @Autowired
    lateinit var jdbc: JdbcClient

    lateinit var home: Path
    val projects: Path get() = home.resolve("projects")
    val exports: Path get() = home.resolve("exports")
    val library: Path get() = home.resolve("library")

    @BeforeEach
    fun startClean() {
        jdbc.sql("UPDATE projects SET cover_item_id = NULL").update()
        TABLES.forEach { jdbc.sql("DELETE FROM $it").update() }
        clock.time = TestClock.START
        heard.nudges.clear()
        screen.front = null
        home = Files.createTempDirectory(ROOT, "music")
        listOf(projects, exports).forEach { it.createDirectories() }
        settings.choose(projects.toString(), exports.toString(), library.toString(), LocalDate.parse("2026-01-01"))
    }

    fun liveSet(
        name: String,
        savedAt: LocalDateTime,
        backups: List<String> = emptyList(),
        folder: String = "2026",
    ): Path {
        val home = projects.resolve("$folder/$name Project")
        home.resolve("Backup").createDirectories()
        backups.forEach { home.resolve("Backup/$name [$it].als").writeText("") }
        return home.resolve("$name.als").also {
            it.writeText("")
            touch(it, savedAt)
        }
    }

    fun export(
        name: String,
        at: LocalDateTime,
        frames: Int = 2000,
    ): Path = exports.resolve(name).also { it.writeBytes(wav(List(frames) { 0.5 })) }.also { touch(it, at) }

    fun touch(
        file: Path,
        at: LocalDateTime,
    ) {
        Files.setLastModifiedTime(file, FileTime.from(at.atZone(ZoneId.systemDefault()).toInstant()))
    }

    fun trackId(name: String): Long = tracks.all().single { it.name == name }.id

    fun page(path: String): String {
        val result = mvc.perform(get(path)).andReturn()
        check(result.response.status == 200) { "$path answered ${result.response.status}" }
        return result.response.contentAsString
    }

    /** Submits a form and returns the reason it was refused, or null when it went through. */
    fun submit(
        path: String,
        vararg fields: Pair<String, Any>,
    ): String? {
        val request = post(path)
        fields.forEach { (name, value) -> request.param(name, value.toString()) }
        val result = mvc.perform(request).andReturn()
        check(result.response.status == 302) { "$path answered ${result.response.status}" }
        return result.flashMap["problem"] as String?
    }

    companion object {
        private val ROOT: Path = Files.createTempDirectory("seal-test").also { it.toFile().deleteOnExit() }
        private val TABLES =
            listOf(
                "nudges",
                "live_time",
                "commitments",
                "notes",
                "versions",
                "board_items",
                "track_folders",
                "tracks",
                "projects",
                "settings",
            )

        @JvmStatic
        @DynamicPropertySource
        fun data(registry: DynamicPropertyRegistry) {
            registry.add("seal.data") { ROOT.resolve("data").toString() }
        }
    }
}
