package dev.seal.service

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/** Makes artwork small enough to show a page full of it. */
object Pictures {
    private const val LONGEST = 1000

    fun small(file: Path): ByteArray {
        val picture = read(file)
        val scale = minOf(1.0, LONGEST.toDouble() / max(picture.width, picture.height))
        val width = (picture.width * scale).roundToInt().coerceAtLeast(1)
        val height = (picture.height * scale).roundToInt().coerceAtLeast(1)
        val small = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val pen = small.createGraphics()
        pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        pen.drawImage(picture, 0, 0, width, height, Color.BLACK, null)
        pen.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()
    }

    /** Skips pixels while reading, so a huge picture doesn't need huge memory. */
    private fun read(file: Path): BufferedImage =
        ImageIO.createImageInputStream(file.toFile()).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: throw IOException("Not a picture: $file")
            try {
                reader.input = input
                val step = (max(reader.getWidth(0), reader.getHeight(0)) / (LONGEST * 2)).coerceAtLeast(1)
                reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) })
            } finally {
                reader.dispose()
            }
        }
}
