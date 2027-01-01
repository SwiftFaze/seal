package dev.seal

import dev.seal.domain.InFront
import dev.seal.service.LiveClock
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DiaryTest : SealTest() {
    @Autowired
    lateinit var liveClock: LiveClock

    private fun inLive(
        title: String,
        minutes: Int,
    ) {
        screen.front = InFront("C:\\Ableton\\Ableton Live 12 Suite.exe", "$title - Ableton Live 12 Suite", 0)
        repeat(minutes * 4) {
            clock.time = clock.time.plusSeconds(15)
            liveClock.look()
        }
    }

    private fun recorded() = jdbc.sql("SELECT COALESCE(SUM(seconds), 0) FROM live_time").query(Int::class.java).single()

    @Test
    fun `adds up the time in Live and nothing else`() {
        liveClock.look()
        inLive("AB12*", 10)
        assertEquals(600, recorded())
        // A plug-in's window counts for the set that is open.
        screen.front = screen.front?.copy(title = "Some Reverb")
        clock.time = clock.time.plusSeconds(15)
        liveClock.look()
        assertEquals("AB12", jdbc.sql("SELECT set_name FROM live_time").query(String::class.java).single())
        screen.front = InFront("C:\\browser.exe", "AB12", 0)
        clock.time = clock.time.plusHours(1)
        liveClock.look()
        assertEquals(615, recorded())
        // Back after a night's sleep: no more than one step.
        screen.front = InFront("C:\\Ableton\\Ableton Live 12 Suite.exe", "AB12 - Ableton Live 12 Suite", 0)
        clock.time = clock.time.plusHours(1)
        liveClock.look()
        assertEquals(645, recorded())
    }

    @Test
    fun `Now goes by the week`() {
        liveSet("AB12", clock.time.minusDays(30))
        scan.scan()
        clock.time = clock.time.minusDays(7)
        liveClock.look()
        inLive("AB12", 30)
        clock.time = TestClock.START
        inLive("AB12 fixed", 90)
        val now = page("/")
        listOf("This week", "1 h 30", "in Live, 30 min the week before", "/?week=2026-12-28").forEach { assertContains(now, it) }
        assertFalse(now.contains("/?week=2027-01-11"))
        val last = page("/?week=2026-12-30")
        listOf("Last week", "in Live", "/?week=2026-12-21", "/?week=2027-01-04").forEach { assertContains(last, it) }
        // Before time was measured there is nothing to say about it.
        val early = page("/?week=2026-12-21")
        assertContains(early, "21 Dec 2026 to 27 Dec 2026")
        assertFalse(early.contains("in Live"))
        assertFalse(early.contains("Time in Live"))
        // A week to come is this one.
        assertContains(page("/?week=2030-01-01"), "This week")
        assertContains(page("/tracks/${trackId("AB12")}"), "2 h in Live")
    }

    @Test
    fun `a year has its days, its hours and its tracks`() {
        liveSet("AB12", clock.time.minusDays(300), listOf("2026-02-01 120000"))
        scan.scan()
        liveClock.look()
        inLive("AB12", 160)
        inLive("Untitled", 20)
        submit("/commitments", "body" to "Finish it")
        val id = jdbc.sql("SELECT id FROM commitments").query(Long::class.java).single()
        submit("/commitments/$id/answer", "outcome" to "DONE")
        val year = page("/year")
        listOf("Hours in Live per month", "2 h 40", "1 of 1 done", "day worked, 2 in 2026", "/year?year=2026")
            .forEach { assertContains(year, it) }
        assertContains(year, "class=\"c\" data-tip=\"Wed 6 Jan, 3 h\nAB12, 2 h 40\"")
        assertContains(year, "data-tip=\"January 2027, 3 h\n1 day worked\"")
        assertContains(year, "data-tip=\"AB12, 2 h 40\"")
        val before = page("/year?year=2026")
        listOf("Days worked per month", "2 days", "/year?year=2027").forEach { assertContains(before, it) }
        assertFalse(before.contains("in Live"))
        // No further than there is something to see.
        assertContains(page("/year?year=1990"), ">2026<")
    }

    @Test
    fun `each list of a track is edited by itself`() {
        liveSet("AB12", clock.time)
        export("AB12.wav", clock.time.minusHours(1))
        scan.scan()
        val id = trackId("AB12")
        assertFalse(page("/tracks/$id").contains("data-edit=\"todos\""))
        submit("/tracks/$id/notes", "kind" to "TODO", "body" to "Hats")
        val html = page("/tracks/$id")
        listOf("todos", "sections", "versions").forEach {
            assertContains(html, "data-edit=\"$it\"")
            assertContains(html, "data-list=\"$it\"")
        }
    }
}
