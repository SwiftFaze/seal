package dev.seal.domain

import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Frames at 128 kbit/s and 48 kHz, each half a second's fraction long, with the given gain in every part. */
fun mp3(
    gains: List<Int>,
    mono: Boolean = false,
    tag: Int = 0,
): ByteArray {
    val id3 = if (tag == 0) ByteArray(0) else "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, tag.toByte()) + ByteArray(tag)
    return gains.fold(id3) { all, gain -> all + frame(gain, mono) }
}

private fun frame(
    gain: Int,
    mono: Boolean,
): ByteArray {
    val frame = ByteArray(384)
    listOf(0xFF, 0xFB, 0x94, if (mono) 0xC0 else 0x00).forEachIndexed { at, byte -> frame[at] = byte.toByte() }
    val first = if (mono) 18 else 20

    fun put(
        at: Int,
        count: Int,
        value: Int,
    ) = repeat(count) { bit ->
        val to = 4 * 8 + at + bit
        if ((value shr (count - 1 - bit)) and 1 == 1) frame[to / 8] = (frame[to / 8].toInt() or (1 shl (7 - to % 8))).toByte()
    }
    repeat(if (mono) 2 else 4) { part ->
        put(first + 59 * part, 12, if (gain == 0) 0 else 100)
        put(first + 59 * part + 21, 8, gain)
    }
    return frame
}

class Mp3Test {
    @Test
    fun `knows how long it is and where it is loud`() {
        val shape = Mp3.read(mp3(listOf(0, 0, 194, 210), tag = 20))
        assertEquals(4 * 1152 / 48_000.0, shape.seconds, 1e-9)
        assertEquals(listOf(0, 0, 0, 0, 25, 25, 100, 100), shape.peaks)
        assertEquals(listOf(100, 100), Mp3.read(mp3(listOf(150), mono = true)).peaks)
    }

    @Test
    fun `steps over what isn't a frame`() {
        assertEquals(2 * 1152 / 48_000.0, Mp3.read(mp3(listOf(200)) + ByteArray(50) { 7 } + mp3(listOf(200))).seconds, 1e-9)
        assertFailsWith<IOException> { Mp3.read(ByteArray(5000)) }
    }
}
