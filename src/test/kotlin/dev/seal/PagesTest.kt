package dev.seal

import dev.seal.domain.wav
import dev.seal.store.BoardStore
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

    @Autowired
    lateinit var board: BoardStore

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
        assertContains(html, "saved the set since this export")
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
        assertTrue(Path.of(versions.ofTrack(id).first().storedPath).startsWith(library))
        assertContains(assertNotNull(send("/tracks/$id/upload", "x.wav", png)), "can't be read as a WAV")
        submit("/tracks/$id/versions/${versions.ofTrack(id).first().id}/unassign")
        assertEquals(1, versions.unsorted().size)
    }

    @Test
    fun `the board holds links, images and sounds, and one can be the cover`() {
        submit("/projects", "name" to "Record", "kind" to "EP", "alias" to "")
        val ep = jdbc.sql("SELECT id FROM projects").query(Long::class.java).single()
        assertNull(submit("/board/links", "url" to "https://youtu.be/abcdefghijk"))
        assertNotNull(submit("/board/links", "url" to "javascript:alert(1)"))
        assertNull(send("/board/files", "art.png", png, "pin" to "project-$ep"))
        assertNull(send("/board/files", "loop.mp3", "ID3 and so on".toByteArray()))
        assertNotNull(send("/board/files", "page.svg", "<svg/>".toByteArray()))
        val art = board.all().single { it.title == "art" }
        submit("/board/${art.id}/pin", "pin" to "project-$ep", "cover" to true)
        assertContains(page("/projects/$ep"), "Use as cover")
        assertNull(submit("/projects/$ep/cover", "itemId" to art.id))
        assertContains(page("/projects/$ep"), "class=\"cover\"")
        assertContains(page("/board"), "youtube-nocookie.com/embed/abcdefghijk")
        mvc.perform(get("/board/${art.id}/file")).andExpect(header().string("Content-Type", "image/png"))
        submit("/board/${art.id}/delete")
        assertFalse(Files.exists(Path.of(assertNotNull(art.storedPath))))
        assertFalse(page("/projects/$ep").contains("class=\"cover\""))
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
        submit("/tracks/$id/project", "projectId" to jdbc.sql("SELECT id FROM projects").query(Long::class.java).single())
        assertContains(page("/"), "Night Bus")
        assertNotNull(submit("/tracks/$id/merge", "into" to id))
    }

    @Test
    fun `scans on demand`() {
        liveSet("AB12", clock.time)
        assertNull(submit("/scan"))
        assertContains(page("/"), "Last looked at your folders")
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
