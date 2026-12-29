package dev.seal.domain

import java.net.URI

/** What can go on the inspiration board, decided by the file's own bytes rather than its name. */
object BoardRules {
    const val SNIFF_BYTES = 16
    private const val FTYP_AT = 4
    private const val FORMAT_AT = 8
    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val YOUTUBE = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val SOUNDCLOUD = setOf("soundcloud.com", "www.soundcloud.com", "on.soundcloud.com")

    /** The media type of a file starting with [head], or null when the board does not take it. */
    fun mediaType(head: ByteArray): String? {
        val text = String(head, Charsets.ISO_8859_1)
        return when {
            text.startsWith("\u0089PNG") -> "image/png"
            text.startsWith("\u00FF\u00D8\u00FF") -> "image/jpeg"
            text.startsWith("GIF8") -> "image/gif"
            text.startsWith("RIFF") && text.startsWith("WEBP", FORMAT_AT) -> "image/webp"
            else -> audioType(text, head)
        }
    }

    private fun audioType(
        text: String,
        head: ByteArray,
    ): String? =
        when {
            text.startsWith("RIFF") && text.startsWith("WAVE", FORMAT_AT) -> "audio/wav"
            text.startsWith("fLaC") -> "audio/flac"
            text.startsWith("OggS") -> "audio/ogg"
            text.startsWith("ftyp", FTYP_AT) -> "audio/mp4"
            text.startsWith("ID3") || isMp3Frame(head) -> "audio/mpeg"
            else -> null
        }

    private fun isMp3Frame(head: ByteArray): Boolean = head.size > 1 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0

    fun isWebLink(url: String): Boolean = uri(url)?.let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() } ?: false

    /** The player address of a YouTube or SoundCloud link, or null when the link only opens in its own page. */
    fun embed(url: String): String? {
        val uri = uri(url) ?: return null
        val host = uri.host?.lowercase()
        return when {
            host in YOUTUBE -> {
                youTubeId(uri)?.let(::youTubePlayer)
            }

            host == "youtu.be" -> {
                uri.path
                    .trim('/')
                    .takeIf(VIDEO_ID::matches)
                    ?.let(::youTubePlayer)
            }

            host in SOUNDCLOUD -> {
                "https://w.soundcloud.com/player/?url=" + java.net.URLEncoder.encode(url.trim(), Charsets.UTF_8)
            }

            else -> {
                null
            }
        }
    }

    private fun youTubeId(uri: URI): String? {
        val fromQuery =
            uri.rawQuery
                ?.split('&')
                ?.firstOrNull { it.startsWith("v=") }
                ?.removePrefix("v=")
        val fromPath = uri.path.takeIf { it.startsWith("/shorts/") }?.removePrefix("/shorts/")
        return (fromQuery ?: fromPath)?.takeIf(VIDEO_ID::matches)
    }

    private fun youTubePlayer(id: String) = "https://www.youtube-nocookie.com/embed/$id"

    private fun uri(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()
}
