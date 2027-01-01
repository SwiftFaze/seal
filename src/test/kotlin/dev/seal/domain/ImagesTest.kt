package dev.seal.domain

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImagesTest {
    private fun type(head: String) = Images.mediaType(head.toByteArray(Charsets.ISO_8859_1))

    @Test
    fun `knows an image by its first bytes`() {
        assertEquals("image/png", type("\u0089PNG\r\n"))
        assertEquals("image/jpeg", type("\u00FF\u00D8\u00FF\u00E0"))
        assertEquals("image/gif", type("GIF89a"))
        assertEquals("image/webp", type("RIFF....WEBP"))
        assertNull(type("RIFF....WAVE"))
        assertNull(type("<svg onload=alert(1)>"))
        assertNull(type(""))
    }
}
