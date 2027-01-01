package dev.seal

import dev.seal.domain.wav
import dev.seal.store.VersionStore
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PagesTest : SealTest() {
    @Autowired
    lateinit var versions: VersionStore

    private val png = "\u0089PNG\r\n\u001a\nrest of it".toByteArray(Charsets.ISO_8859_1)

    private fun trackWithExport(): Long {
        liveSet("AB12", clock.time.minusDays(1))
        export("AB12.wav", clock.time.minusDays(2))
        scan.scan()
        return trackId("AB12")
    }

    private fun send(
        path: String,
        name: String,
        bytes: ByteArray,
        vararg fields: Pair<String, String>,
    ): String? {
        val request = multipart(path).file(MockMultipartFile("file", name, null, bytes))
        fields.forEach { (field, value) -> request.param(field, value) }
        return mvc
            .perform(request)
            .andExpect(status().isFound)
            .andReturn()
            .flashMap["problem"] as String?
    }

    @Test
    fun `asks for the folders first`() {
        jdbc.sql("DELETE FROM settings").update()
        mvc.perform(get("/")).andExpect(redirectedUrl("/settings"))
        assertContains(page("/settings"), "Where is your music?")
        val folders = arrayOf("projects" to projects, "exports" to exports, "since" to "2026-01-01")
        assertContains(assertNotNull(submit("/settings/folders", *folders, "library" to exports.resolve("in"))), "folder of its own")
        assertContains(assertNotNull(submit("/settings/folders", *folders, "library" to "relative")), "full path")
        assertNull(submit("/settings/folders", *folders, "library" to library))
        assertContains(page("/settings"), library.toString())
    }

    @Test
    fun `a note keeps its moment and its version`() {
        val id = trackWithExport()
        val version = versions.ofTrack(id).single()
        submit("/tracks/$id/notes", "kind" to "TODO", "body" to "<b>Snare</b>", "versionId" to version.id, "seconds" to 1.5)
        val html = page("/tracks/$id")
        assertContains(html, "data-at=\"1.5\"")
        assertContains(html, "&lt;b&gt;Snare&lt;/b&gt;")
        assertContains(html, "Saved since the last export")
        val note = jdbc.sql("SELECT id FROM notes").query(Long::class.java).single()
        submit("/tracks/$id/notes/$note/kind", "kind" to "AFTER_RELEASE")
        assertNotNull(submit("/tracks/${id + 1}/notes/$note/delete"))
        assertNotNull(submit("/tracks/$id/notes/$note/kind", "kind" to "FIX"))
    }

    @Test
    fun `serves audio in ranges`() {
        val version = versions.ofTrack(trackWithExport()).single()
        mvc
            .perform(get("/versions/${version.id}/audio").header("Range", "bytes=0-3"))
            .andExpect(status().isPartialContent)
            .andExpect(header().string("Content-Type", "audio/wav"))
        mvc
            .perform(get("/versions/${version.id}/info"))
            .andExpect(jsonPath("$.track").value("AB12"))
            .andExpect(jsonPath("$.peaks.length()").value(600))
        mvc.perform(get("/versions/999/audio")).andExpect(status().isNotFound)
        mvc.perform(get("/versions/999/info")).andExpect(status().isNotFound)
    }

    @Test
    fun `takes a WAV by hand and refuses anything else`() {
        val id = trackWithExport()
        assertNull(send("/tracks/$id/upload", "..\\..\\by hand.wav", wav(List(1000) { 0.1 })))
        assertEquals("by hand.wav", versions.ofTrack(id).first().fileName)
        assertContains(page("/tracks/$id"), "Compare with AB12.wav of 4 Jan")
        assertTrue(Path.of(versions.ofTrack(id).first().storedPath).startsWith(library))
        assertContains(assertNotNull(send("/tracks/$id/upload", "x.wav", png)), "can't be read as a WAV")
        submit("/tracks/$id/versions/${versions.ofTrack(id).first().id}/unassign")
        assertEquals(1, versions.unsorted().size)
    }

    @Test
    fun `sections and details of a track can change`() {
        val id = trackWithExport()
        submit("/tracks/$id/sections", "name" to "Drop 3")
        val section = assertNotNull(tracks.find(id)).sections.single()
        submit("/tracks/$id/sections/${section.id}", "done" to true)
        assertContains(page("/tracks/$id"), "25%")
        submit("/tracks/$id/sections/${section.id}/delete")
        submit("/tracks/$id/describe", "name" to "Night Bus", "alias" to "Side B")
        assertContains(page("/tracks"), "Night Bus")
        submit("/projects", "name" to "Record", "kind" to "EP", "alias" to "")
        val project = jdbc.sql("SELECT id FROM projects").query(Long::class.java).single()
        submit("/tracks/$id/project", "projectId" to project)
        assertContains(page("/projects/$project"), "Night Bus")
        assertNotNull(submit("/tracks/$id/merge", "into" to id))
    }

    @Test
    fun `the vault sorts by the Ableton projects, and exports without one come last`() {
        // "Old" was begun first and saved last.
        liveSet("Old", clock.time.minusDays(1), listOf("2026-02-01 120000"))
        liveSet("Young", clock.time.minusDays(5))
        export("mystery.wav", clock.time.minusDays(3))
        scan.scan()
        val names = { path: String -> Regex("class=\"name\"[^>]*>([^<]+)<").findAll(page(path)).map { it.groupValues[1] }.toList() }
        // A new export doesn't make a project newer, and one without a project comes after them all.
        export("Young.wav", clock.time.minusHours(1))
        scan.scan()
        assertEquals(listOf("Old", "Young", "mystery.wav"), names("/tracks"))
        assertEquals(listOf("Young", "Old", "mystery.wav"), names("/tracks?sort=CREATED"))
        // A folder older than the saves Live still remembers says when the project really began.
        jdbc.sql("UPDATE track_folders SET created_at = '2025-10-11T09:00:00' WHERE name = 'Young'").update()
        scan.scan()
        assertEquals(listOf("Old", "Young", "mystery.wav"), names("/tracks?sort=CREATED"))
        // By export they are one list, and what was never exported ends it.
        assertEquals(listOf("Young", "mystery.wav", "Old"), names("/tracks?sort=EXPORTED"))
        assertContains(page("/tracks"), "Recently exported")
        val stray = versions.unsorted().single().id
        // Being on a project changes nothing about where it is listed.
        submit("/projects", "name" to "Record", "kind" to "EP", "alias" to "")
        submit("/tracks/${trackId("Old")}/project", "projectId" to jdbc.sql("SELECT id FROM projects").query(Long::class.java).single())
        assertEquals(listOf("Old", "Young", "mystery.wav"), names("/tracks"))
        assertContains(page("/tracks"), "Record, 0%")
        assertContains(page("/tracks"), "No project")
        assertContains(page("/tracks"), "/unsorted#export-$stray")
        assertContains(page("/unsorted"), "id=\"export-$stray\"")
        submit("/versions/$stray/dismiss")
        assertFalse(page("/tracks").contains("mystery.wav"))
    }

    @Test
    fun `scans on demand`() {
        liveSet("AB12", clock.time)
        assertNull(submit("/scan"))
        assertContains(page("/settings"), "Last scan: ")
    }

    @Test
    fun `section times name the ring and show what isn't written`() {
        val id = trackWithExport()
        listOf("Intro", "Drop", "Outro").forEach { submit("/tracks/$id/sections", "name" to it) }
        assertContains(page("/tracks/$id"), "Set section times")
        assertContains(assertNotNull(submit("/tracks/$id/sections/times", "starts" to "0,1.5,1.2")), "start after the one before")
        assertNotNull(submit("/tracks/$id/sections/times", "starts" to "0,0.5,1,1.5"))
        assertNull(submit("/tracks/$id/sections/times", "starts" to "0,0.5"))
        assertEquals(listOf(0.0, 0.5, null), tracks.find(id)?.sections?.map { it.startsAt })
        val html = page("/tracks/$id")
        assertContains(html, "Change section times")
        // Nothing is ticked yet, so only the intro of the two seconds counts as written.
        assertContains(html, "data-written=\"0.25\"")
    }

    @Test
    fun `the player shows one export, and a to-do keeps its frequency`() {
        val id = trackWithExport()
        val version = jdbc.sql("SELECT id FROM versions").query(Long::class.java).single()
        assertContains(page("/tracks/$id"), "/tracks/$id/player?version=$version")
        val say = { body: String, seconds: Any, hertz: Any ->
            val moment = arrayOf("versionId" to version, "seconds" to seconds, "hertz" to hertz)
            submit("/tracks/$id/notes", "kind" to "TODO", "body" to body, *moment)
        }
        say("Boxy", 1.5, 210.4)
        say("Harsh", 1, 3456)
        say("Hiss", 0.5, 12000)
        say("Longer", 1, "")
        say("No such place", 99, 100)
        say("No such sound", 1, 99000)
        val html = page("/tracks/$id/player")
        listOf("0:01, 210 Hz", "0:01, 3.5 kHz", "0:00, 12 kHz").forEach { assertContains(html, it) }
        listOf("data-hertz=\"210.4\"", "data-version=\"$version\"").forEach { assertContains(html, it) }
        assertEquals(3, "data-hertz".toRegex().findAll(html).count())
        // From any other page such a to-do leads into the player.
        submit("/projects", "name" to "Song", "kind" to "SINGLE", "trackId" to id)
        assertContains(page("/"), "href=\"/tracks/$id/player\"")
        submit("/tracks", "name" to "Silent")
        mvc.perform(get("/tracks/${trackId("Silent")}/player")).andExpect(redirectedUrl("/tracks/${trackId("Silent")}"))
    }

    @Test
    fun `a project shows how long its tracks are apart from how far along`() {
        val id = trackWithExport()
        submit("/projects", "name" to "Song", "kind" to "SINGLE", "trackId" to id)
        val html = page("/projects/${tracks.find(id)?.projectId}")
        listOf("width:88.0%", "Today 0%", "Arrangement").forEach { assertContains(html, it) }
        assertFalse(html.contains("no export"))
    }

    @Test
    fun `a cover can come straight from a file`() {
        submit("/projects", "name" to "Song", "kind" to "SINGLE")
        val id = jdbc.sql("SELECT id FROM projects").query(Long::class.java).single()
        val fields = arrayOf("name" to "Song", "alias" to "", "deadline" to "2027-05-01")
        val sound = "ID3 and so on".toByteArray()
        assertContains(assertNotNull(send("/projects/$id/describe", "loop.mp3", sound, *fields)), "has to be an image")
        assertContains(page("/projects/$id"), "No cover")
        listOf("art.png", "new.png").forEach { assertNull(send("/projects/$id/describe", it, png, *fields)) }
        // Only the new one is left, in the database and on disk.
        val cover = jdbc.sql("SELECT id FROM board_items").query(Long::class.java).single()
        assertContains(page("/projects/$id"), "/covers/$cover")
        mvc.perform(get("/covers/$cover")).andExpect(header().string("Content-Type", "image/png"))
        assertEquals(1, Files.list(library.resolve("covers")).use { it.count() })
        submit("/projects/$id/delete")
        mvc.perform(get("/covers/$cover")).andExpect(status().isNotFound)
        assertEquals(0, Files.list(library.resolve("covers")).use { it.count() })
    }

    @Test
    fun `a form leads back to the page it was sent from`() {
        val id = trackWithExport()
        val add = { from: String ->
            mvc.perform(post("/tracks/$id/notes").param("kind", "TODO").param("body", "Hats").header("Referer", "http://localhost$from"))
        }
        add("/").andExpect(redirectedUrl("/"))
        add("/tracks/$id?version=3").andExpect(redirectedUrl("/tracks/$id?version=3"))
        mvc.perform(post("/tracks/$id/lock")).andExpect(redirectedUrl("/tracks/$id"))
    }

    @Test
    fun `other sites can neither read nor write`() {
        mvc.perform(post("/scan").header("Origin", "https://evil.example").header("Host", "localhost")).andExpect(status().isForbidden)
        mvc.perform(post("/scan").header("Sec-Fetch-Site", "cross-site")).andExpect(status().isForbidden)
        mvc.perform(get("/versions/1/info").header("Sec-Fetch-Site", "cross-site")).andExpect(status().isForbidden)
        mvc.perform(get("http://evil.example/")).andExpect(status().isForbidden)
        mvc.perform(get("/").header("Sec-Fetch-Site", "cross-site").header("Sec-Fetch-Mode", "navigate")).andExpect(status().isOk)
        mvc.perform(post("/tracks").param("name", " ").header("Referer", "https://evil.example//x")).andExpect(redirectedUrl("/"))
    }

    @Test
    fun `something that is gone leads home with a reason`() {
        mvc.perform(get("/tracks/12345")).andExpect(redirectedUrl("/"))
        mvc.perform(get("/projects/12345")).andExpect(redirectedUrl("/"))
    }
}
