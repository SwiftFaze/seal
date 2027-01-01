package dev.seal.web

import jakarta.servlet.http.HttpServletRequest
import java.net.URI

/**
 * The page a form was sent from, so the same form works on more than one page. Never the host, so a forged Referer
 * can't lead off this computer.
 */
internal fun HttpServletRequest.sentFrom(): String? {
    val page = getHeader("Referer")?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val path = page.rawPath?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: return null
    return path + (page.rawQuery?.let { "?$it" } ?: "")
}

internal fun HttpServletRequest.back(otherwise: String) = "redirect:" + (sentFrom() ?: otherwise)
