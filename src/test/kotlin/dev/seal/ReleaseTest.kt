package dev.seal

import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import dev.seal.domain.mp3
import dev.seal.domain.wav
import dev.seal.store.ProjectStore
import dev.seal.store.VersionStore
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.time.LocalDateTime
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseTest : SealTest() {
    @Autowired
    lateinit var store: ProjectStore

    @Autowired
    lateinit var versions: VersionStore

    private val summer = LocalDateTime.parse("2025-07-01T12:00:00")
    private val out: Path get() = home.resolve("released")

    @BeforeEach
    fun chooseFolder() {
        out.createDirectories()
        assertNull(submit("/settings/releases", "alias" to "Moth", "folder" to out, "alias" to "", "folder" to ""))
    }

    private fun put(
        path: String,
        bytes: ByteArray,
        at: LocalDateTime = summer,
    ) {
        val file = out.resolve(path)
        file.parent.createDirectories()
        file.writeBytes(bytes)
        touch(file, at)
        if (file.parent != out) touch(file.parent, at)
    }

    private fun song(frames: Int = 2000) = wav(List(frames) { 0.5 })

    private fun picture(size: Int = 1500): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    private fun released(name: String): Project = store.all().single { it.name == name && it.releasedAt != null }

    @Test
    fun `a folder with one track is a single, with its artwork and its own date`() {
        put("Kiln/Kiln.wav", song())
        put("Kiln/Kiln.mp3", mp3(listOf(200)))
        put("Kiln/broken cover.png", "not a picture".toByteArray())
        put("Kiln/shot.png", picture(), summer.minusDays(1))
        touch(out.resolve("Kiln"), summer)
        assertEquals(1, scan.scan()?.newReleases)
        assertEquals(0, scan.scan()?.newReleases)
        val single = released("Kiln")
        assertEquals(ProjectKind.SINGLE to summer, single.kind to single.releasedAt)
        assertEquals("Moth", single.alias)
        val cover = mvc.perform(get("/covers/${single.coverId}")).andReturn().response
        assertEquals("image/jpeg", cover.contentType)
        assertEquals(1000, ImageIO.read(cover.contentAsByteArray.inputStream()).width)
        // The music stays where it is.
        assertEquals(out.resolve("Kiln/Kiln.wav").toString(), versions.ofTrack(trackId("Kiln")).single().storedPath)
        assertContains(page("/projects"), "Moth, 1 Jul 2025")
        assertContains(page("/projects/${single.id}"), "Released 1 Jul 2025")
        assertContains(page("/tracks/${trackId("Kiln")}"), ">Released<")
        assertContains(page("/tracks"), "Released")
        assertContains(page("/settings"), out.toString())
    }

    @Test
    fun `a folder with more tracks is an EP in the order its readme gives`() {
        listOf("A1" to 2000, "B2" to 2100, "C3" to 2200).forEach { (name, frames) -> put("Tides/$name.wav", song(frames)) }
        put("Tides/B2 copy.wav", song(2100))
        put("Tides/README.md", "# Tides\n1. C3\n2. A1\n3. B2\n".toByteArray())
        assertEquals(1, scan.scan()?.newReleases)
        val ep = released("Tides")
        assertEquals(ProjectKind.EP, ep.kind)
        assertEquals(listOf("C3", "A1", "B2"), tracks.ofProject(ep.id).map { it.name })
        assertContains(page("/tracks"), "Tides, released")
        // Artwork that comes later is still picked up.
        put("Tides/cover.png", picture(40))
        scan.scan()
        assertNotNull(released("Tides").coverId)
    }

    @Test
    fun `loose files are singles, and an MP3 will do`() {
        put("Moth - Ember.wav", song())
        put("Ember.wav", song(3000))
        put("Dusk.mp3", mp3(List(40) { 200 }))
        put("Pale/Pale.wav", song())
        put("pale.wav", song())
        put("noise.png", picture(40))
        assertEquals(3, scan.scan()?.newReleases)
        assertEquals(setOf("Ember", "Dusk", "Pale"), store.all().map { it.name }.toSet())
        assertEquals(3.0, versions.ofTrack(trackId("Ember")).single().seconds)
        val dusk = versions.ofTrack(trackId("Dusk")).single()
        val audio = mvc.perform(get("/versions/${dusk.id}/audio")).andReturn().response
        assertEquals("audio/mpeg", audio.contentType)
        assertTrue(out.resolve("Dusk.mp3").readBytes().contentEquals(audio.contentAsByteArray))
    }

    @Test
    fun `a track Seal already knows is the one that came out`() {
        liveSet("AB12", LocalDateTime.parse("2026-02-01T10:00:00"))
        export("AB12.wav", LocalDateTime.parse("2026-02-02T10:00:00"))
        export("Moth - Loner.wav", LocalDateTime.parse("2026-02-02T10:00:00"))
        put("AB12/ab12.wav", song(4000))
        put("Loner/Loner.wav", song())
        scan.scan()
        val track = tracks.all().single { it.name == "AB12" }
        assertEquals(released("ab12").id, track.projectId)
        // The end file plays, also when something was exported after it.
        assertEquals(listOf(4.0, 2.0), versions.ofTrack(track.id).map { it.seconds })
        assertEquals(2, versions.ofTrack(trackId("Loner")).size)
        assertFalse(page("/").contains("again</h2>"))
    }

    @Test
    fun `running work is left alone until it is released`() {
        liveSet("AB12", clock.time.minusDays(2))
        scan.scan()
        submit("/projects", "name" to "AB12", "kind" to "SINGLE", "alias" to "Moth", "trackId" to trackId("AB12"))
        put("AB12/AB12.wav", song())
        assertEquals(0, scan.scan()?.newReleases)
        val id = store.all().single().id
        listOf("IDEA", "BUILD", "ARRANGEMENT", "POLISH", "MIX", "MASTER", "ARTWORK").forEach {
            submit("/tracks/${trackId("AB12")}/stage", "stage" to it, "done" to true)
        }
        assertNull(submit("/projects/$id/release"))
        assertEquals(1, scan.scan()?.newReleases)
        assertEquals(id, store.all().single().id)
        assertTrue(versions.ofTrack(trackId("AB12")).single().released)
    }

    @Test
    fun `waits for a folder that is still being filled, and says what can't be read`() {
        put("Kiln/Kiln.wav", song(), clock.time)
        put("Wreck/Wreck.wav", song().copyOf(400))
        val report = assertNotNull(scan.scan())
        assertEquals(0, report.newReleases)
        assertContains(report.problems.single(), "Wreck")
        assertEquals(emptyList(), store.all())
        clock.time = clock.time.plusMinutes(5)
        assertEquals(1, scan.scan()?.newReleases)
    }

    @Test
    fun `a folder needs an alias and can't be Seal's own`() {
        assertContains(assertNotNull(submit("/settings/releases", "alias" to "", "folder" to out)), "which alias")
        assertContains(assertNotNull(submit("/settings/releases", "alias" to "Moth", "folder" to library)), "own folder")
        assertNull(submit("/settings/releases", "alias" to "", "folder" to ""))
        assertEquals(emptyList(), settings.releases())
        assertEquals(0, library.listDirectoryEntries().size)
    }
}
