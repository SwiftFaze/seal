package dev.seal.web

import dev.seal.domain.RuleBroken
import dev.seal.service.ProjectService
import dev.seal.service.ScanService
import dev.seal.service.SettingsService
import dev.seal.store.VersionStore
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.net.URI

/** What the top bar shows on every page. */
data class Bar(
    val ready: Boolean,
    val unsorted: Int,
    val scanning: Boolean,
)

@ControllerAdvice
class EveryPage(
    private val settings: SettingsService,
    private val versions: VersionStore,
    private val scan: ScanService,
) {
    @ModelAttribute("bar")
    fun bar(request: HttpServletRequest): Bar? =
        if (request.method != "GET") null else Bar(settings.folders() != null, versions.unsorted().size, scan.busy)

    /** A refused action leads back to the page it was tried on, with the reason at the top. */
    @ExceptionHandler(RuleBroken::class)
    fun refused(
        broken: RuleBroken,
        request: HttpServletRequest,
        redirect: RedirectAttributes,
    ): String {
        redirect.addFlashAttribute("problem", broken.message)
        return "redirect:" + if (request.method == "GET") "/" else pageOf(request)
    }

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun tooBig(
        request: HttpServletRequest,
        redirect: RedirectAttributes,
    ): String = refused(RuleBroken("That file is over 600 MB, more than Seal takes."), request, redirect)

    /** Only the path, so a forged Referer can't lead off this computer. */
    private fun pageOf(request: HttpServletRequest): String {
        val path = request.getHeader("Referer")?.let { runCatching { URI(it).rawPath }.getOrNull() }
        return path?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: "/"
    }
}

/** Any change can move a percentage, so today's is noted after each one. */
@Component
class ProgressLogger(
    private val projects: ProjectService,
) : HandlerInterceptor,
    WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this)
    }

    override fun afterCompletion(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
        ex: Exception?,
    ) {
        if (request.method == "POST") projects.logProgress()
    }
}
