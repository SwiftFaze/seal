package dev.seal.web

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URI

/**
 * Seal has no login because it only listens on this computer, but any web page open in the same browser can still send
 * requests to it. This refuses those: a request has to be addressed to this computer by name, and must not come from
 * another site unless it only opens a page.
 */
@Component
class LocalOnly : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        if (request.serverName.lowercase() !in HOSTS || isFromElsewhere(request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN)
            return
        }
        response.setHeader("X-Content-Type-Options", "nosniff")
        response.setHeader("X-Frame-Options", "DENY")
        response.setHeader("Referrer-Policy", "same-origin")
        chain.doFilter(request, response)
    }

    private fun isFromElsewhere(request: HttpServletRequest): Boolean {
        val opensPage = request.method == "GET" && request.getHeader("Sec-Fetch-Mode") == "navigate"
        if (opensPage) return false
        val site = request.getHeader("Sec-Fetch-Site")
        if (site != null && site !in setOf("same-origin", "none")) return true
        val origin = request.getHeader("Origin") ?: return false
        return runCatching { URI(origin).authority }.getOrNull() != request.getHeader("Host")
    }

    private companion object {
        val HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")
    }
}
