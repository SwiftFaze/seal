package dev.seal.domain

/** Which files can be a cover, decided by their own bytes rather than their name. */
object Images {
    const val SNIFF_BYTES = 16
    private const val FORMAT_AT = 8

    /** The media type of an image starting with [head], or null when it isn't one Seal takes. */
    fun mediaType(head: ByteArray): String? {
        val text = String(head, Charsets.ISO_8859_1)
        return when {
            text.startsWith("\u0089PNG") -> "image/png"
            text.startsWith("\u00FF\u00D8\u00FF") -> "image/jpeg"
            text.startsWith("GIF8") -> "image/gif"
            text.startsWith("RIFF") && text.startsWith("WEBP", FORMAT_AT) -> "image/webp"
            else -> null
        }
    }
}
