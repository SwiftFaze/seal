package dev.seal.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals

/** A stereo WAV at 1000 Hz whose left channel holds [levels], one per frame. */
fun wav(
    levels: List<Double>,
    code: Int = 3,
    bits: Int = 32,
    extensible: Boolean = false,
): ByteArray {
    val frame = 2 * bits / 8
    val format = if (extensible) 40 else 16
    val buffer = ByteBuffer.allocate(12 + 8 + 6 + 8 + format + 8 + levels.size * frame).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray()).putInt(buffer.capacity() - 8).put("WAVE".toByteArray())
    // An odd-sized chunk first, padded to even, like the JUNK that Live writes.
    buffer.put("JUNK".toByteArray()).putInt(5).put(ByteArray(6))
    buffer.put("fmt ".toByteArray()).putInt(format)
    buffer
        .putShort((if (extensible) 0xFFFE else code).toShort())
        .putShort(2)
        .putInt(1000)
        .putInt(1000 * frame)
    buffer.putShort(frame.toShort()).putShort(bits.toShort())
    if (extensible) {
        buffer
            .putShort(22)
            .putShort(bits.toShort())
            .putInt(3)
            .putShort(code.toShort())
            .put(ByteArray(14))
    }
    buffer.put("data".toByteArray()).putInt(levels.size * frame)
    levels.forEach { level -> listOf(level, 0.0).forEach { sample(buffer, it, code, bits) } }
    return buffer.array()
}

private fun sample(
    buffer: ByteBuffer,
    level: Double,
    code: Int,
    bits: Int,
) {
    when {
        code == 3 -> buffer.putFloat(level.toFloat())
        bits == 16 -> buffer.putShort((level * 32767).toInt().toShort())
        bits == 24 -> (level * 8388607).toInt().let { buffer.putShort(it.toShort()).put((it shr 16).toByte()) }
        else -> buffer.putInt((level * 2147483647).toInt())
    }
}

class WavTest {
    private val rising = List(1200) { if (it < 600) 0.25 else -0.5 }

    private fun check(bytes: ByteArray) {
        val shape = Wav.read(bytes.inputStream())
        assertEquals(1.2, shape.seconds)
        assertEquals(Wav.SLICES, shape.peaks.size)
        assertEquals(listOf(25, 50), listOf(shape.peaks.first(), shape.peaks.last()))
    }

    @Test
    fun `reads what a DAW exports`() {
        check(wav(rising))
        check(wav(rising, extensible = true))
        for (bits in listOf(16, 24, 32)) check(wav(rising, code = 1, bits = bits))
    }

    @Test
    fun `draws clipping as full and garbage as silence`() {
        val peaks = Wav.read(wav(List(600) { if (it == 0) 3.0 else Double.NaN }).inputStream()).peaks
        assertEquals(listOf(100, 0), peaks.take(2))
    }

    @Test
    fun `refuses what it can't read`() {
        val whole = wav(rising)
        assertThrows<IOException> { Wav.read("not a wav at all".byteInputStream()) }
        assertThrows<IOException> { Wav.read(whole.copyOf(whole.size - 100).inputStream()) }
        assertThrows<IOException> { Wav.read(wav(rising, code = 2, bits = 16).inputStream()) }
    }

    @Test
    fun `a silent file with no frames is still a file`() {
        assertEquals(0.0, Wav.read(wav(emptyList()).inputStream()).seconds)
    }
}
