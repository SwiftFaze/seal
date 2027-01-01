package dev.seal.service

import dev.seal.domain.InFront
import dev.seal.domain.InLive
import dev.seal.domain.LiveTime
import dev.seal.store.LiveTimeStore
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** What is in front on this computer, or null when that can't be told. */
fun interface Screen {
    fun inFront(): InFront?
}

/** Adds up the time Live is really used. Nothing about any other program is kept. */
@Service
class LiveClock(
    private val screen: Screen,
    private val times: LiveTimeStore,
    private val clock: Clock,
) {
    private var lastLook: LocalDateTime? = null
    private var lastSet = ""

    @Synchronized
    fun look() {
        val now = LocalDateTime.now(clock)
        // After sleep or a long pause, only one usual step counts.
        val passed = lastLook?.let { Duration.between(it, now).seconds.coerceIn(0, LONGEST_STEP) } ?: 0
        lastLook = now
        val front = screen.inFront()?.takeIf(InLive::working) ?: return
        // A plug-in's window doesn't say which set it belongs to: that is the one that was open.
        lastSet = InLive.setName(front.title) ?: lastSet
        if (passed > 0) times.add(LiveTime(LocalDate.now(clock), lastSet, passed.toInt()))
    }

    private companion object {
        const val LONGEST_STEP = 30L
    }
}

@Component
@ConditionalOnProperty("seal.rounds", havingValue = "true", matchIfMissing = true)
class LiveWatch(
    private val liveClock: LiveClock,
) {
    @Scheduled(fixedRateString = "PT15S")
    fun look() = liveClock.look()
}
