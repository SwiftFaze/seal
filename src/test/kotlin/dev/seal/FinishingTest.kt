package dev.seal

import dev.seal.domain.NoteKind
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
        members.forEach { assertNull(submit("/tracks/$it/project", "projectId" to id)) }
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
        assertContains(page("/projects/$ep"), "tracks closed")
        submit("/projects/$ep/artwork-done", "done" to true)
        assertContains(page("/projects/$ep"), "Release Record")
        assertNull(submit("/projects/$ep/release"))
        assertContains(page("/projects/$ep"), "Released ")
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
        assertEquals("A single is one track.", submit("/tracks/${newTrack("Other")}/project", "projectId" to single))
        assertEquals("A single closes when you release it.", submit("/tracks/$track/lock"))
        submit("/projects/$ep/park", "parked" to true)
        newProject("Second")
        assertContains(assertNotNull(submit("/projects/$ep/park", "parked" to false)), "already working on Second")
    }

    @Test
    fun `a project can't be moved to a date that has passed`() {
        val ep = newProject("Record")
        val edit = { date: String -> submit("/projects/$ep/describe", "name" to "Side A", "alias" to "", "deadline" to date) }
        assertContains(assertNotNull(edit("2020-01-01")), "still to come")
        assertNull(edit("2027-06-01"))
        assertContains(page("/"), "Side A")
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
        assertNull(edit(ep, *ids.reversed().map { "$it" to "" }.toTypedArray()))
        assertEquals(ids.reversed(), tracks.ofProject(ep).map { it.id })
        assertContains(assertNotNull(edit(ep, "${ids[0]}" to "", "${ids[0]}" to "")), "twice")
        assertNull(edit(ep, "${ids[2]}" to "", "" to "New, and loud", "${ids[1]}" to ""))
        assertEquals(listOf("Three", "New, and loud", "Two"), tracks.ofProject(ep).map { it.name })
        // Without a list in the form, the tracks stay.
        submit("/projects/$ep/describe", "name" to "Renamed", "alias" to "", "deadline" to "2027-05-01")
        assertContains(page("/"), "Renamed")
        submit("/projects/$ep/delete")
        assertEquals(4, tracks.all().count { it.projectId == null })
    }

    /** Saves a project's Edit window with these tracks, each an id or else a new name; those in [focused] are in focus. */
    private fun edit(
        project: Long,
        vararg members: Pair<String, String>,
        focused: Set<String> = emptySet(),
    ): String? {
        val rows = members.flatMap { (id, name) -> listOf("track" to id, "title" to name, "focused" to (id in focused)) }
        val fields = listOf("name" to "Record", "alias" to "", "deadline" to "2027-05-01", "listed" to true)
        return submit("/projects/$project/describe", *(fields + rows).toTypedArray())
    }

    @Test
    fun `focus is part of editing a project, and a refused edit changes nothing`() {
        val ids = listOf("One", "Two", "Three").map { "${newTrack(it)}" }
        val ep = newProject("Record", "EP", *ids.map { it.toLong() }.toLongArray())
        val rows = ids.map { it to "" }.toTypedArray()
        val inFocus = { tracks.ofProject(ep).filter { it.focused }.map { it.name } }
        assertNull(edit(ep, *rows, focused = setOf(ids[0], ids[1])))
        assertNull(edit(ep, *rows, focused = setOf(ids[1], ids[2])))
        assertEquals(listOf("Two", "Three"), inFocus())
        assertContains(assertNotNull(edit(ep, *rows.reversedArray(), "" to "Fourth", focused = ids.toSet())), "Only 2 tracks")
        assertEquals(listOf("One", "Two", "Three"), tracks.ofProject(ep).map { it.name })
        assertEquals(listOf("Two", "Three"), inFocus())
        assertFalse(tracks.all().any { it.name == "Fourth" })
        assertNull(edit(ep, rows[0], rows[1]))
        assertFalse(assertNotNull(tracks.find(ids[2].toLong())).focused)
    }

    @Test
    fun `a commitment made by mistake can be removed, an answered one can't`() {
        submit("/commitments", "body" to "test")
        val first = jdbc.sql("SELECT id FROM commitments").query(Long::class.java).single()
        assertContains(page("/"), "/commitments/$first/remove")
        assertNull(submit("/commitments/$first/remove"))
        assertEquals(0, jdbc.sql("SELECT count(*) FROM commitments").query(Int::class.java).single())

        assertNull(submit("/commitments", "body" to "Finish the mix"))
        val second = jdbc.sql("SELECT id FROM commitments").query(Long::class.java).single()
        jdbc.sql("UPDATE commitments SET due_on = '2020-01-05'").update()
        assertContains(page("/"), "/commitments/$second/remove")
        submit("/commitments/$second/answer", "outcome" to "DONE")
        assertContains(assertNotNull(submit("/commitments/$second/remove")), "already answered")
    }

    @Test
    fun `a commitment is answered on Sunday, unless it is done early`() {
        assertNull(submit("/commitments", "body" to "Finish the mix"))
        assertContains(assertNotNull(submit("/commitments", "body" to "And another")), "One commitment")
        newProject("Record", "EP", newTrack("One"))
        val id = jdbc.sql("SELECT id FROM commitments").query(Long::class.java).single()
        assertEquals("There's still time until Sunday.", submit("/commitments/$id/answer", "outcome" to "NO"))
        assertContains(page("/"), "By Sunday")
        clock.time = clock.time.plusDays(4)
        assertContains(page("/"), "Did you do it?")
        assertNull(submit("/commitments/$id/answer", "outcome" to "PARTLY"))
        assertContains(page("/"), "What will you finish by Sunday?")
        assertContains(page("/"), "Commit to it again")
        assertNull(submit("/commitments/$id/undo"))
        assertContains(page("/"), "Did you do it?")
        assertNull(submit("/commitments/$id/answer", "outcome" to "PARTLY"))
        assertContains(assertNotNull(submit("/commitments/$id/answer", "outcome" to "DONE")), "already answered")
    }

    @Test
    fun `a closed track that was saved again can be left closed until the next save`() {
        val set = liveSet("One", clock.time.minusDays(1))
        scan.scan()
        val id = trackId("One")
        finish(id)
        newProject("Record", "EP", id)
        assertNull(submit("/tracks/$id/lock"))
        touch(set, clock.time.plusHours(1))
        scan.scan()
        assertContains(page("/"), "You saved One again")
        clock.time = clock.time.plusHours(2)
        assertNotNull(submit("/tracks/$id/leave-closed", "idea" to " "))
        assertNull(submit("/tracks/$id/leave-closed", "idea" to "Shorter outro"))
        assertEquals("Shorter outro", notes.ofTrack(id).single().body)
        assertFalse(page("/").contains("You saved One again"))
        touch(set, clock.time.plusHours(1))
        scan.scan()
        assertContains(page("/"), "You saved One again")
        assertNull(submit("/tracks/$id/leave-closed"))
    }

    @Test
    fun `a project can start with a track, or make a new one`() {
        val track = newTrack("Song")
        assertNull(submit("/projects", "name" to "Song", "kind" to "SINGLE", "trackId" to track))
        assertEquals(projectStore.all().single().id, tracks.find(track)?.projectId)
        val ep = newProject("Record")
        assertNull(edit(ep, "" to "Brand new"))
        assertContains(assertNotNull(edit(ep, "" to " ")), "Give the new track a name")
        assertNull(edit(ep, "${tracks.ofProject(ep).single().id}" to ""))
        assertEquals(listOf("Brand new"), tracks.ofProject(ep).map { it.name })
        assertContains(page("/projects/$ep"), "Brand new")
        listOf("Record", "Song", "No to-dos.").forEach { assertContains(page("/"), it) }
    }

    @Test
    fun `Now lists what is left to do, and changing a project happens on its own page`() {
        assertContains(page("/"), "Nothing is running")
        val (other, focused, solo) = listOf("Other", "Focused", "Solo").map(::newTrack)
        val ep = newProject("Record", "EP", other, focused)
        newProject("Song", "SINGLE", solo)
        submit("/tracks/$focused/focus", "on" to true)
        listOf(other, focused, solo).forEach { submit("/tracks/$it/notes", "kind" to "TODO", "body" to "To-do of $it") }
        submit("/tracks/$other/notes", "kind" to "NOTE", "body" to "Just a thought")
        val listed = { Regex("To-do of (\\d+)</span>").findAll(page("/")).map { it.groupValues[1].toLong() }.toList() }
        assertEquals(listOf(focused, solo, other), listed())
        val controls = listOf("edit-project", "add-track", "Put in focus", "Track order settled", "new-project")
        controls.forEach { assertFalse(page("/").contains(it), it) }
        controls.dropLast(1).forEach { assertContains(page("/projects/$ep"), it) }
        assertFalse(page("/").contains("Just a thought"))

        // A to-do ticked today stays, so a wrong tick can be taken back; tomorrow it is gone.
        val note = notes.ofTrack(solo).single().id
        submit("/tracks/$solo/notes/$note/done", "done" to true)
        assertContains(page("/"), "to-do done")
        assertEquals(listOf(focused, solo, other), listed())
        clock.time = clock.time.plusDays(1)
        assertEquals(listOf(focused, other), listed())
    }

    @Test
    fun `draws a project from its first day to its date`() {
        val track = newTrack("One")
        newProject("Record", "EP", track)
        submit("/tracks/$track/stage", "stage" to "IDEA", "done" to true)
        clock.time = clock.time.plusDays(10)
        submit("/tracks/$track/stage", "stage" to "BUILD", "done" to true)
        assertContains(page("/"), "data-points=\"0:9,10:26\"")
        // Past its date, the drawing goes on until today.
        clock.time = clock.time.plusYears(1)
        assertContains(page("/"), "data-today=\"375\" data-due=\"84\" data-days=\"375\"")
    }

    @Test
    fun `a parked project whose date has passed gets a new one`() {
        val ep = newProject("Record")
        assertNull(submit("/projects/$ep/park", "parked" to true))
        assertContains(page("/projects/$ep"), "Resume")
        clock.time = clock.time.plusYears(1)
        assertNull(submit("/projects/$ep/park", "parked" to false))
        assertEquals(LocalDate.parse("2028-04-06"), projectStore.find(ep)?.deadline)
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
        assertContains(page("/"), "days late")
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
