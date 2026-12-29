package dev.seal.domain

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/** The length of a recording and the loudest point of each of its slices, from 0 to 100. */
data class WavShape(
    val seconds: Double,
    val peaks: List<Int>,
)

/**
 * Reads a WAV far enough to draw it. Live exports 32-bit float, which the JDK's own audio classes do not reliably
 * open, so the few formats a DAW writes are decoded here.
 */
object Wav {
    const val SLICES = 600
    private const val PCM = 1
    private const val FLOAT = 3
    private const val EXTENSIBLE = 0xFFFE
    private const val FORMAT_BYTES = 16
    private const val SUBFORMAT_AT = 24
    private const val FULL = 100
    private const val UNSIGNED_SHORT = 0xFFFF
    private const val UNSIGNED_INT = 0xFFFFFFFFL

    private class Format(
        val code: Int,
        val channels: Int,
        val rate: Int,
        val bits: Int,
    ) {
        val frameBytes = channels * bits / Byte.SIZE_BITS
    }

    fun read(stream: InputStream): WavShape {
        val input = DataInputStream(stream.buffered(1 shl 16))
        try {
            if (tag(input) != "RIFF") throw IOException("Not a WAV file")
            size(input)
            if (tag(input) != "WAVE") throw IOException("Not a WAV file")
            return chunks(input)
        } catch (e: EOFException) {
            throw IOException("The WAV file is cut short", e)
        }
    }

    private fun chunks(input: DataInputStream): WavShape {
        var format: Format? = null
        while (true) {
            val name = tag(input)
            val size = size(input)
            when (name) {
                "fmt " -> format = format(input, size)
                "data" -> return shape(input, size, format ?: throw IOException("The WAV file has no format"))
                else -> input.skipNBytes(size + size % 2)
            }
        }
    }

    private fun format(
        input: DataInputStream,
        size: Long,
    ): Format {
        if (size !in FORMAT_BYTES..UNSIGNED_SHORT) throw IOException("Unreadable WAV format")
        val body = ByteArray((size + size % 2).toInt()).also(input::readFully)
        val fields = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        val declared = fields.short.toInt() and UNSIGNED_SHORT
        val channels = fields.short.toInt()
        val rate = fields.int
        val bits = fields.getShort(FORMAT_BYTES - 2).toInt()
        val code = if (declared == EXTENSIBLE && size > SUBFORMAT_AT) fields.getShort(SUBFORMAT_AT).toInt() else declared
        val format = Format(code, channels, rate, bits)
        if (!isKnown(format)) throw IOException("Unsupported WAV format ($code, $bits bit)")
        return format
    }

    private fun isKnown(format: Format): Boolean {
        val widths = mapOf(PCM to setOf(16, 24, 32), FLOAT to setOf(32))[format.code].orEmpty()
        return format.bits in widths && format.channels > 0 && format.rate > 0
    }

    private fun shape(
        input: DataInputStream,
        size: Long,
        format: Format,
    ): WavShape {
        val frames = size / format.frameBytes
        val loudest = DoubleArray(SLICES)
        val buffer = ByteArray(format.frameBytes * 4096)
        var frame = 0L
        while (frame < frames) {
            val wanted = minOf(buffer.size.toLong(), (frames - frame) * format.frameBytes).toInt()
            input.readFully(buffer, 0, wanted)
            val samples = ByteBuffer.wrap(buffer, 0, wanted).order(ByteOrder.LITTLE_ENDIAN)
            repeat(wanted / format.frameBytes) {
                val slice = (frame * SLICES / frames).toInt()
                repeat(format.channels) { loudest[slice] = maxOf(loudest[slice], level(samples, format)) }
                frame++
            }
        }
        return WavShape(frames.toDouble() / format.rate, loudest.map { (it.coerceAtMost(1.0) * FULL).roundToInt() })
    }

    /** The next sample's distance from silence, where 1 is full scale. */
    private fun level(
        samples: ByteBuffer,
        format: Format,
    ): Double =
        when {
            format.code == FLOAT -> samples.float.toDouble().let { if (it.isFinite()) abs(it) else 0.0 }
            format.bits == 16 -> abs(samples.short / 32768.0)
            format.bits == 24 -> abs(int24(samples) / 8388608.0)
            else -> abs(samples.int / 2147483648.0)
        }

    private fun int24(samples: ByteBuffer): Int {
        val low = samples.short.toInt() and UNSIGNED_SHORT
        return (samples.get().toInt() shl 16) or low
    }

    private fun tag(input: DataInputStream) = String(ByteArray(4).also(input::readFully), Charsets.US_ASCII)

    private fun size(input: DataInputStream) = Integer.reverseBytes(input.readInt()).toLong() and UNSIGNED_INT
}
