package dev.seal

import dev.seal.domain.EventKind
import dev.seal.store.VersionStore
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.io.path.createDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanTest : SealTest() {
    @Autowired
    lateinit var versions: VersionStore

    private val monday = LocalDateTime.parse("2027-01-04T21:00:00")

    @Test
    fun `finds projects and the days they were worked on`() {
        liveSet("AB12", monday, listOf("2026-12-07 210330", "2026-12-07 220000", "2026-12-08 211045", "not a date"))
        liveSet("Ancient", LocalDateTime.parse("2019-05-05T10:00:00"))
        assertEquals(1, scan.scan()?.newTracks)
        val days = listOf("2027-01-04", "2026-12-08", "2026-12-07").map(LocalDate::parse)
        assertEquals(days, tracks.sessionDays(trackId("AB12")))
        assertEquals(0, scan.scan()?.newTracks)
    }

    @Test
    fun `keeps a copy of every export, even over the same name`() {
        liveSet("AB12", monday)
        export("AB12.wav", monday)
        assertEquals(1, scan.scan()?.newVersions)
        assertEquals(0, scan.scan()?.newVersions)
        export("AB12.wav", monday.plusHours(2), frames = 3000)
        assertEquals(1, scan.scan()?.newVersions)
        val kept = versions.ofTrack(trackId("AB12"))
        assertEquals(listOf(3.0, 2.0), kept.map { it.seconds })
        assertTrue(kept.all { Files.exists(Path.of(it.storedPath)) })
        assertEquals(2, library.resolve("versions").listDirectoryEntries().size)
    }

    @Test
    fun `leaves a file alone while it may still be written, and says when one can't be read`() {
        export("AB12.wav", clock.time.minusSeconds(3))
        exports.resolve("broken.wav").also { it.writeText("nope") }.also { touch(it, monday) }
        val report = assertNotNull(scan.scan())
        assertEquals(0, report.newVersions)
        assertContains(report.problems.single(), "broken.wav")
        assertEquals(0, library.resolve("versions").listDirectoryEntries().size)
    }

    @Test
    fun `an unclear export waits to be sorted, and its next version follows`() {
        liveSet("AB12", monday)
        export("take3.wav", monday)
        scan.scan()
        val stray = versions.unsorted().single()
        assertContains(page("/unsorted"), "take3.wav")
        assertNull(submit("/versions/${stray.id}/assign", "trackId" to trackId("AB12")))
        export("take3.wav", monday.plusHours(1))
        scan.scan()
        assertEquals(2, versions.ofTrack(trackId("AB12")).size)
        assertTrue(versions.unsorted().isEmpty())
    }

    @Test
    fun `an unclear export can become its own track or be hidden`() {
        export("one.wav", monday)
        export("two.wav", monday)
        scan.scan()
        val (first, second) = versions.unsorted().sortedBy { it.fileName }
        submit("/versions/${first.id}/new-track")
        submit("/versions/${second.id}/dismiss")
        assertEquals(listOf("one"), tracks.all().map { it.name })
        assertTrue(versions.unsorted().isEmpty())
        assertEquals("Choose a track first.", submit("/versions/${second.id}/assign"))
    }

    @Test
    fun `a project folder that was moved is still the same track`() {
        val set = liveSet("AB12", monday)
        scan.scan()
        val archive = projects.resolve("archive").createDirectories()
        Files.move(set.parent, archive.resolve("AB12 Project"))
        assertEquals(0, scan.scan()?.newTracks)
        assertEquals(1, tracks.all().size)
    }

    @Test
    fun `saving a closed track is noticed once a day`() {
        val set = liveSet("AB12", monday)
        scan.scan()
        val id = trackId("AB12")
        assertNull(submit("/tracks/$id/lock"))
        scan.scan()
        assertEquals(listOf(EventKind.LOCKED), tracks.events(id).map { it.kind })
        touch(set, clock.time.plusHours(1))
        scan.scan()
        scan.scan()
        assertEquals(listOf(EventKind.REOPENED, EventKind.LOCKED), tracks.events(id).map { it.kind })
    }

    @Test
    fun `a missing folder is reported, not fatal`() {
        Files.delete(exports)
        assertEquals(listOf("The exports folder couldn't be read."), scan.scan()?.problems)
    }

    @Test
    fun `merging brings folders, versions and saves together`() {
        liveSet("AB12", monday)
        liveSet("fixed", monday.minusDays(1))
        export("fixed.wav", monday)
        scan.scan()
        assertNull(submit("/tracks/${trackId("fixed")}/merge", "into" to trackId("AB12")))
        export("fixed2.wav", monday.plusHours(1))
        assertEquals(0, scan.scan()?.newTracks)
        val id = tracks.all().single().id
        assertEquals(2, versions.ofTrack(id).size)
        assertEquals(2, tracks.sessionDays(id).size)
    }
}
