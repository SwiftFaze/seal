package dev.seal.domain

import java.io.IOException
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Measures an MP3 without decoding it. Every frame says how strongly its samples were scaled, which follows the
 * loudness closely enough to draw. Reads MPEG-1 Layer III, which is what music is released in.
 */
object Mp3 {
    private val BITRATES = listOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val RATES = listOf(44_100, 48_000, 32_000)
    private const val HEADER = 4
    private const val CHECKSUM = 2
    private const val ID3_HEADER = 10
    private const val SIDE_INFO = 32
    private const val GRANULE_BITS = 59
    private const val GAIN_AT = 21
    private const val GAIN_BITS = 8
    private const val LENGTH_BITS = 12
    private const val UNIT_GAIN = 210
    private const val FRAME_SAMPLES = 1152.0
    private const val FULL = 100

    /** MPEG-1 Layer III, the first 15 bits after which comes whether there is a checksum. */
    private const val KIND = 0x7FFD

    private class Frame(
        val length: Int,
        val rate: Int,
        val channels: Int,
        val sideInfoAt: Int,
    )

    fun read(bytes: ByteArray): WavShape {
        val levels = mutableListOf<Double>()
        var seconds = 0.0
        var at = afterTag(bytes)
        while (at + HEADER + CHECKSUM + SIDE_INFO <= bytes.size) {
            val frame = frame(bytes, at)
            if (frame == null) {
                at++
                continue
            }
            repeat(2) { levels += level(bytes, frame, it) }
            seconds += FRAME_SAMPLES / frame.rate
            at += frame.length
        }
        if (levels.isEmpty()) throw IOException("Not an MP3 file")
        return WavShape(seconds, peaks(levels))
    }

    private fun afterTag(bytes: ByteArray): Int {
        if (bytes.size < ID3_HEADER || String(bytes, 0, 3, Charsets.US_ASCII) != "ID3") return 0
        return ID3_HEADER + (6..9).fold(0) { size, at -> (size shl 7) or (bytes[at].toInt() and 0x7F) }
    }

    private fun frame(
        bytes: ByteArray,
        at: Int,
    ): Frame? {
        val header = bits(bytes, at * Byte.SIZE_BITS, Int.SIZE_BITS)
        val bitrate = BITRATES.getOrNull((header ushr 12) and 0xF) ?: 0
        val rate = RATES.getOrNull((header ushr 10) and 0x3)
        if (header ushr 17 != KIND || bitrate == 0 || rate == null) return null
        val checksum = if ((header ushr 16) and 1 == 1) 0 else CHECKSUM
        return Frame(
            length = 144_000 * bitrate / rate + ((header ushr 9) and 1),
            rate = rate,
            channels = if ((header ushr 6) and 0x3 == 0x3) 1 else 2,
            sideInfoAt = at + HEADER + checksum,
        )
    }

    /** The loudest channel of one of a frame's two halves. */
    private fun level(
        bytes: ByteArray,
        frame: Frame,
        half: Int,
    ): Double {
        val first = frame.sideInfoAt * Byte.SIZE_BITS + if (frame.channels == 1) 18 else 20
        return (0 until frame.channels).maxOf { channel ->
            val at = first + GRANULE_BITS * (half * frame.channels + channel)
            val silent = bits(bytes, at, LENGTH_BITS) == 0
            if (silent) 0.0 else 2.0.pow((bits(bytes, at + GAIN_AT, GAIN_BITS) - UNIT_GAIN) / 4.0)
        }
    }

    private fun bits(
        bytes: ByteArray,
        from: Int,
        count: Int,
    ): Int = (from until from + count).fold(0) { value, at -> (value shl 1) or ((bytes[at / 8].toInt() shr (7 - at % 8)) and 1) }

    private fun peaks(levels: List<Double>): List<Int> {
        val slices = minOf(Wav.SLICES, levels.size)
        val drawn = List(slices) { sqrt(levels.subList(it * levels.size / slices, (it + 1) * levels.size / slices).average()) }
        val loudest = drawn.max().takeIf { it > 0 } ?: 1.0
        return drawn.map { (it / loudest * FULL).roundToInt() }
    }
}
