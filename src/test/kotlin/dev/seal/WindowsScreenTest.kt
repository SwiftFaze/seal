package dev.seal

import dev.seal.service.WindowsScreen
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import kotlin.test.assertTrue

class WindowsScreenTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `Windows says what is in front`() {
        val screen = WindowsScreen()
        // Nothing is in front while the screen is locked.
        val front = screen.inFront() ?: return
        assertTrue(front.program.endsWith(".exe", ignoreCase = true), front.program)
        assertTrue(front.idleSeconds >= 0)
    }
}
