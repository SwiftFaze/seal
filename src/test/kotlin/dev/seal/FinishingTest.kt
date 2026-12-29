package dev.seal

import dev.seal.domain.NoteKind
import dev.seal.domain.Progress
import dev.seal.domain.ProjectKind
import dev.seal.domain.Stage
import dev.seal.service.NudgeService
import dev.seal.service.ProjectService
import dev.seal.service.SafetyCopy
import dev.seal.store.NoteStore
import dev.seal.store.ProjectStore
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate
import kotlin.io.path.listDirectoryEntries
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The point of Seal: what it takes to finish something, and what happens when you go back on it. */
class FinishingTest : SealTest() {
    @Autowired
    lateinit var projectStore: ProjectStore

    @Autowired
    lateinit var projectService: ProjectService

    @Autowired
    lateinit var notes: NoteStore

    @Autowired
    lateinit var nudges: NudgeService

    @Autowired
    lateinit var copies: SafetyCopy

    private fun newTrack(name: String): Long {
        submit("/tracks", "name" to name)
        return trackId(name)
    }

    private fun newProject(
        name: String,
        kind: String = "EP",
        vararg members: Long,
    ): Long {
        assertNull(submit("/projects", "name" to name, "kind" to kind, "alias" to "Side A", "deadline" to "2027-03-31"))
        val id = projectStore.all().first().id
        members.forEach { assertNull(submit("/projects/$id/tracks", "trackId" to it)) }
        return id
    }

    private fun finish(trackId: Long) =
        Stage.entries.forEach { assertNull(submit("/tracks/$trackId/stage", "stage" to it, "done" to true)) }

    @Test
    fun `an EP goes out only when every track is closed and its last steps are done`() {
        val (one, two) = listOf(newTrack("One"), newTrack("Two"))
        val ep = newProject("Record", "EP", one, two)
        assertContains(assertNotNull(submit("/tracks/$one/lock")), "Idea is still open")
        listOf(one, two).forEach(::finish)
        assertNull(submit("/tracks/$one/lock"))
        assertEquals("Still open: Two.", submit("/projects/$ep/release"))
        assertNull(submit("/tracks/$two/lock"))
        assertEquals("Settle the track order first.", submit("/projects/$ep/release"))
        submit("/projects/$ep/order-done", "done" to true)
        assertEquals("Finish the artwork first.", submit("/projects/$ep/release"))
        submit("/projects/$ep/artwork-done", "done" to true)
        assertNull(submit("/projects/$ep/release"))
        assertContains(page("/projects/$ep"), "100%")
        assertContains(assertNotNull(submit("/tracks/$one/unlock", "reason" to "one more tweak")), "is released")
    }

    @Test
    fun `a closed track only takes ideas for later, and needs a reason to open`() {
        val id = newTrack("One")
        submit("/tracks/$id/notes", "kind" to "TODO", "body" to "Louder snare")
        submit("/tracks/$id/lock")
        assertEquals(NoteKind.AFTER_RELEASE, notes.ofTrack(id).single().kind)
        assertContains(assertNotNull(submit("/tracks/$id/notes", "kind" to "NOTE", "body" to "Hm")), "is closed")
        assertContains(assertNotNull(submit("/tracks/$id/stage", "stage" to "MIX", "done" to false)), "is closed")
        assertNull(submit("/tracks/$id/notes", "kind" to "AFTER_RELEASE", "body" to "Darker intro"))
        assertContains(assertNotNull(submit("/tracks/$id/unlock", "reason" to "  ")), "Say why")
        assertNull(submit("/tracks/$id/unlock", "reason" to "The kick clips"))
        assertContains(page("/tracks/$id"), "The kick clips")
        assertFalse(assertNotNull(tracks.find(id)).locked)
    }

    @Test
    fun `polishing ends`() {
        val id = newTrack("One")
        repeat(5) { assertNull(submit("/tracks/$id/notes", "kind" to "FIX", "body" to "Fix $it")) }
        assertContains(assertNotNull(submit("/tracks/$id/notes", "kind" to "FIX", "body" to "Fix 6")), "ends at 5")
        assertContains(assertNotNull(submit("/tracks/$id/stage", "stage" to "POLISH", "done" to true)), "Finish the list")
        val fixes = notes.ofTrack(id)
        fixes.drop(1).forEach { submit("/tracks/$id/notes/${it.id}/done", "done" to true) }
        submit("/tracks/$id/notes/${fixes.first().id}/delete")
        assertNull(submit("/tracks/$id/stage", "stage" to "POLISH", "done" to true))
    }

    @Test
    fun `a card moves along the kanban and back`() {
        val id = newTrack("One")
        val ep = newProject("Record", "EP", id)
        assertNull(submit("/tracks/$id/move", "stage" to "MIX"))
        var track = assertNotNull(tracks.find(id))
        assertEquals(Stage.MIX, Progress.column(track, ProjectKind.EP))
        assertTrue(track.sections.all { it.done })
        submit("/tracks/$id/move", "stage" to "ARRANGEMENT")
        track = assertNotNull(tracks.find(id))
        assertEquals(setOf(Stage.IDEA, Stage.BUILD), track.stages)
        assertEquals(4, track.sections.count { it.done })
        submit("/tracks/$id/move", "stage" to "ARRANGEMENT")
        assertEquals(track, tracks.find(id))
        submit("/tracks/$id/move", "stage" to "IDEA")
        assertEquals(0, Progress.ofTrack(assertNotNull(tracks.find(id)), ProjectKind.EP))
        assertNull(submit("/tracks/$id/move"))
        assertTrue(assertNotNull(tracks.find(id)).locked)
        assertContains(assertNotNull(submit("/tracks/$id/move", "stage" to "MIX")), "is closed")
        assertContains(page("/projects/$ep"), "data-label=\"Closed\"")
    }

    @Test
    fun `open fixes hold a card in polish`() {
        val id = newTrack("One")
        newProject("Record", "EP", id)
        submit("/tracks/$id/move", "stage" to "POLISH")
        repeat(2) { submit("/tracks/$id/notes", "kind" to "FIX", "body" to "Fix $it") }
        assertEquals("One can't go past Polish: 2 fixes still open.", submit("/tracks/$id/move", "stage" to "MIX"))
        assertNotNull(submit("/tracks/$id/move"))
        assertEquals(Stage.POLISH, Progress.column(assertNotNull(tracks.find(id)), ProjectKind.EP))
        assertNull(submit("/tracks/$id/move", "stage" to "BUILD"))
    }

    @Test
    fun `two tracks in focus and no more`() {
        val ids = listOf("One", "Two", "Three").map(::newTrack)
        newProject("Record", "EP", *ids.toLongArray())
        ids.take(2).forEach { assertNull(submit("/tracks/$it/focus", "on" to true)) }
        assertContains(assertNotNull(submit("/tracks/${ids[2]}/focus", "on" to true)), "One and Two are in focus")
        submit("/tracks/${ids[0]}/focus", "on" to false)
        assertNull(submit("/tracks/${ids[2]}/focus", "on" to true))
        assertNotNull(submit("/tracks/${newTrack("Stray")}/focus", "on" to true))
    }

    @Test
    fun `one EP and one single at a time`() {
        val ep = newProject("First")
        assertContains(assertNotNull(submit("/projects", "name" to "Second", "kind" to "EP", "alias" to "")), "already working on First")
        val track = newTrack("Song")
        val single = newProject("Song", "SINGLE", track)
        assertEquals("A single is one track.", submit("/projects/$single/tracks", "trackId" to newTrack("Other")))
        assertEquals("A single closes when you release it.", submit("/tracks/$track/lock"))
        submit("/projects/$ep/park", "parked" to true)
        newProject("Second")
        assertContains(assertNotNull(submit("/projects/$ep/park", "parked" to false)), "already working on Second")
    }

    @Test
    fun `releasing a single closes its track`() {
        val track = newTrack("Song")
        val single = newProject("Song", "SINGLE", track)
        assertTrue(assertNotNull(tracks.find(track)).focused)
        assertNotNull(submit("/projects/$single/release"))
        finish(track)
        assertNull(submit("/projects/$single/release"))
        assertTrue(assertNotNull(tracks.find(track)).locked)
        assertContains(page("/projects"), "Released")
    }

    @Test
    fun `without a date a single gets two months`() {
        submit("/projects", "name" to "Song", "kind" to "SINGLE", "alias" to "")
        assertEquals(LocalDate.parse("2027-03-06"), projectStore.all().single().deadline)
        assertContains(
            assertNotNull(submit("/projects", "name" to "X", "kind" to "EP", "alias" to "", "deadline" to "2020-01-01")),
            "still to come",
        )
    }

    @Test
    fun `tracks can be reordered, taken off, and outlive their project`() {
        val ids = listOf("One", "Two", "Three").map(::newTrack)
        val ep = newProject("Record", "EP", *ids.toLongArray())
        assertNull(submit("/projects/$ep/order", "order" to ids.reversed().joinToString(",")))
        assertEquals(ids.reversed(), tracks.ofProject(ep).map { it.id })
        assertNotNull(submit("/projects/$ep/order", "order" to "${ids[0]},${ids[0]},${ids[1]}"))
        submit("/projects/$ep/tracks/${ids[0]}/remove")
        assertEquals(2, tracks.ofProject(ep).size)
        submit("/projects/$ep/describe", "name" to "Renamed", "alias" to "", "deadline" to "2027-05-01")
        assertContains(page("/projects/$ep"), "Renamed")
        submit("/projects/$ep/delete")
        assertEquals(3, tracks.all().count { it.projectId == null })
    }

    @Test
    fun `a commitment is answered on Sunday, unless it is done early`() {
        assertNull(submit("/commitments", "body" to "Finish the mix"))
        assertContains(assertNotNull(submit("/commitments", "body" to "And another")), "One commitment")
        val id = jdbc.sql("SELECT id FROM commitments").query(Long::class.java).single()
        assertEquals("There's still time until Sunday.", submit("/commitments/$id/answer", "outcome" to "NO"))
        assertContains(page("/"), "By Sunday")
        clock.time = clock.time.plusDays(4)
        assertContains(page("/"), "Did you do it?")
        assertNull(submit("/commitments/$id/answer", "outcome" to "PARTLY"))
        assertContains(page("/"), "What will you finish by Sunday?")
        assertContains(assertNotNull(submit("/commitments/$id/answer", "outcome" to "DONE")), "already answered")
    }

    @Test
    fun `nudges about a neglected focus track once, and not when switched off`() {
        val track = newTrack("One")
        newProject("Record", "EP", track)
        submit("/tracks/$track/focus", "on" to true)
        assertNull(nudges.nudge())
        clock.time = clock.time.plusDays(8)
        submit("/settings/reminders", "on" to false)
        assertNull(nudges.nudge())
        submit("/settings/reminders", "on" to true)
        assertEquals("idle-$track", nudges.nudge()?.subject)
        assertNull(nudges.nudge())
        assertEquals(1, heard.nudges.size)
    }

    @Test
    fun `measures pace from where the first day ended`() {
        val track = newTrack("One")
        val ep = newProject("Record", "EP", track)
        submit("/tracks/$track/stage", "stage" to "IDEA", "done" to true)
        clock.time = clock.time.plusDays(20)
        assertContains(page("/"), "Behind.")
        submit("/tracks/$track/stage", "stage" to "BUILD", "done" to true)
        val pace = projectService.standing(assertNotNull(projectStore.find(ep))).pace
        // 9% on the first day, 26% twenty days later: 74% to go at 0.85% a day.
        assertEquals(LocalDate.parse("2027-01-26").plusDays(88), pace.landsOn)
        assertContains(page("/projects/$ep"), "days late")
    }

    @Test
    fun `copies the database once a day and keeps two weeks of them`() {
        repeat(16) {
            copies.makeToday()
            copies.makeToday()
            clock.time = clock.time.plusDays(1)
        }
        assertEquals(14, library.resolve("database").listDirectoryEntries().size)
    }
}
