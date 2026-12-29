package dev.seal.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardRulesTest {
    private fun type(head: String) = BoardRules.mediaType(head.toByteArray(Charsets.ISO_8859_1))

    @Test
    fun `knows a file by its first bytes`() {
        assertEquals("image/png", type("\u0089PNG\r\n"))
        assertEquals("image/jpeg", type("\u00FF\u00D8\u00FF\u00E0"))
        assertEquals("image/gif", type("GIF89a"))
        assertEquals("image/webp", type("RIFF....WEBP"))
        assertEquals("audio/wav", type("RIFF....WAVE"))
        assertEquals("audio/flac", type("fLaC"))
        assertEquals("audio/ogg", type("OggS"))
        assertEquals("audio/mp4", type("....ftypM4A "))
        assertEquals("audio/mpeg", type("ID3"))
        assertEquals("audio/mpeg", type("\u00FF\u00FB"))
        assertNull(type("<svg onload=alert(1)>"))
        assertNull(type(""))
    }

    @ParameterizedTest
    @CsvSource(
        "https://www.youtube.com/watch?t=3&v=abcdefghijk, https://www.youtube-nocookie.com/embed/abcdefghijk",
        "https://youtu.be/abcdefghijk, https://www.youtube-nocookie.com/embed/abcdefghijk",
        "https://youtube.com/shorts/abcdefghijk, https://www.youtube-nocookie.com/embed/abcdefghijk",
        "https://soundcloud.com/a/b, https://w.soundcloud.com/player/?url=https%3A%2F%2Fsoundcloud.com%2Fa%2Fb",
    )
    fun `plays known links in place`(
        link: String,
        player: String,
    ) = assertEquals(player, BoardRules.embed(link))

    @Test
    fun `other links only open`() {
        assertNull(BoardRules.embed("https://example.com/watch?v=abcdefghijk"))
        assertNull(BoardRules.embed("https://youtube.com/watch?v=\"><script>"))
        assertTrue(BoardRules.isWebLink("https://example.com/a"))
        assertFalse(BoardRules.isWebLink("javascript:alert(1)"))
        assertFalse(BoardRules.isWebLink("example.com"))
    }
}
