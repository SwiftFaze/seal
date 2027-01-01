package dev.seal.domain

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTimeTest {
    private val live = "C:\\ProgramData\\Ableton\\Live 12 Suite\\Program\\Ableton Live 12 Suite.exe"

    @Test
    fun `counts Live in front while somebody is there`() {
        assertTrue(InLive.working(InFront(live, "", 0)))
        assertTrue(InLive.working(InFront(live, "", 299)))
        assertFalse(InLive.working(InFront(live, "", 300)))
        assertFalse(InLive.working(InFront("C:\\Program Files\\Browser\\browser.exe", "AB12 - Ableton Live 12 Suite", 0)))
        assertFalse(InLive.working(InFront("C:\\ProgramData\\Ableton\\Live 12 Suite\\Extensions\\Ableton Index.exe", "", 0)))
    }

    @Test
    fun `reads the set from the title`() {
        assertEquals("AB12", InLive.setName("AB12 - Ableton Live 12 Suite"))
        assertEquals("night-bus-fixed", InLive.setName("night-bus-fixed* - Ableton Live 12 Suite"))
        assertEquals("AB12", InLive.setName("take 2* [AB12] - Ableton Live 12 Suite"))
        assertEquals("one - two", InLive.setName("one - two - Ableton Live 11 Lite"))
        assertNull(InLive.setName("Some Reverb/1-Audio"))
    }
}
