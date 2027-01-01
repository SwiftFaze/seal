package dev.seal.service

import dev.seal.domain.InFront
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle
import kotlin.jvm.optionals.getOrNull

/** Asks Windows which window is in front and when a key or the mouse was last touched. */
@Component
class WindowsScreen : Screen {
    private val log = LoggerFactory.getLogger(javaClass)
    private val windows by lazy {
        if (!System.getProperty("os.name").startsWith("Windows")) return@lazy null
        runCatching { Windows() }.onFailure { log.warn("Time in Live can't be measured: {}", it.message) }.getOrNull()
    }

    override fun inFront(): InFront? = windows?.inFront()

    private class Windows {
        private val linker = Linker.nativeLinker()
        private val user = SymbolLookup.libraryLookup("user32", Arena.global())
        private val kernel = SymbolLookup.libraryLookup("kernel32", Arena.global())
        private val foreground = call(user, "GetForegroundWindow", ADDRESS)
        private val processOf = call(user, "GetWindowThreadProcessId", JAVA_INT, ADDRESS, ADDRESS)
        private val ancestor = call(user, "GetAncestor", ADDRESS, ADDRESS, JAVA_INT)
        private val textOf = call(user, "GetWindowTextW", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT)
        private val lastInput = call(user, "GetLastInputInfo", JAVA_INT, ADDRESS)
        private val ticks = call(kernel, "GetTickCount", JAVA_INT)

        private fun call(
            library: SymbolLookup,
            name: String,
            answer: MemoryLayout,
            vararg takes: MemoryLayout,
        ): MethodHandle = linker.downcallHandle(library.find(name).orElseThrow(), FunctionDescriptor.of(answer, *takes))

        fun inFront(): InFront? =
            Arena.ofConfined().use { arena ->
                val window = foreground.invokeWithArguments() as MemorySegment
                if (window.address() == 0L) return null
                val id = arena.allocate(JAVA_INT)
                processOf.invokeWithArguments(window, id)
                val process = ProcessHandle.of(Integer.toUnsignedLong(id.get(JAVA_INT, 0))).getOrNull()
                val program = process?.info()?.command()?.getOrNull() ?: return null
                // A plug-in or dialog belongs to Live's main window, which has the set's name.
                val main = ancestor.invokeWithArguments(window, ROOT_OWNER) as MemorySegment
                InFront(program, title(main, arena), idleSeconds(arena))
            }

        private fun title(
            window: MemorySegment,
            arena: Arena,
        ): String {
            val text = arena.allocate(TITLE_LENGTH * 2L)
            val length = textOf.invokeWithArguments(window, text, TITLE_LENGTH) as Int
            return String(text.asSlice(0, length * 2L).toArray(JAVA_BYTE), Charsets.UTF_16LE)
        }

        private fun idleSeconds(arena: Arena): Long {
            val info = arena.allocate(JAVA_INT, 2)
            info.set(JAVA_INT, 0, info.byteSize().toInt())
            lastInput.invokeWithArguments(info)
            // Both count milliseconds and start over after 49 days; the difference stays right.
            return Integer.toUnsignedLong(ticks.invokeWithArguments() as Int - info.get(JAVA_INT, JAVA_INT.byteSize())) / 1000
        }
    }

    private companion object {
        const val ROOT_OWNER = 3
        const val TITLE_LENGTH = 512
    }
}
