package dev.seal.service

import dev.seal.domain.Nudge
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import java.awt.AWTException
import java.awt.Color
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.net.URI
import kotlin.concurrent.thread

/** Says something to the user outside the page. */
fun interface Notifier {
    /** False when nothing could be shown, so the nudge is not counted as sent. */
    fun notify(nudge: Nudge): Boolean
}

/** Seal's icon in the Windows notification area: opens the page, shows nudges, and is the way to turn Seal off. */
@Component
class Tray(
    private val context: ConfigurableApplicationContext,
    @Value("\${server.port}") private val port: Int,
    @Value("\${seal.tray:true}") private val wanted: Boolean,
) : Notifier {
    private val log = LoggerFactory.getLogger(javaClass)
    private var icon: TrayIcon? = null

    fun show() {
        if (!wanted || GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return
        val menu =
            PopupMenu().apply {
                add(item("Open Seal") { browse(port) })
                addSeparator()
                add(item("Quit") { quit() })
            }
        val shown = TrayIcon(picture(), "Seal", menu).apply { addActionListener { browse(port) } }
        try {
            SystemTray.getSystemTray().add(shown)
            icon = shown
        } catch (e: AWTException) {
            log.warn("No notification area icon: {}", e.message)
        }
    }

    override fun notify(nudge: Nudge): Boolean {
        val shown = icon ?: return false
        shown.displayMessage("Seal", nudge.message, TrayIcon.MessageType.NONE)
        return true
    }

    private fun item(
        label: String,
        action: () -> Unit,
    ) = MenuItem(label).apply { addActionListener { action() } }

    private fun quit() {
        icon?.let { SystemTray.getSystemTray().remove(it) }
        // Not on the AWT thread, which the shutdown waits for.
        thread {
            kotlin.system.exitProcess(
                org.springframework.boot.SpringApplication
                    .exit(context),
            )
        }
    }

    /** The favicon's drawing: a red tile, a ring and a solid centre. */
    private fun picture(): BufferedImage {
        val image = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB)
        val pen = image.createGraphics()
        pen.color = Color(RED)
        pen.fillRect(0, 0, SIZE, SIZE)
        pen.color = Color(INK)
        pen.fillRect(SIZE / 8, SIZE / 8, SIZE * 3 / 4, SIZE * 3 / 4)
        pen.color = Color(RED)
        pen.fillRect(SIZE / 4, SIZE / 4, SIZE / 2, SIZE / 2)
        pen.color = Color(INK)
        pen.fillRect(SIZE * 3 / 8, SIZE * 3 / 8, SIZE / 4, SIZE / 4)
        pen.dispose()
        return image
    }

    companion object {
        private const val SIZE = 16
        private const val RED = 0xFF3B2F
        private const val INK = 0x0C0C12

        /** By number: Windows tries `localhost` as IPv6 first, where Seal does not listen, and waits for that to fail. */
        fun browse(port: Int) {
            runCatching { Desktop.getDesktop().browse(URI("http://127.0.0.1:$port/")) }
        }
    }
}
