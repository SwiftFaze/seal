package dev.seal.web

import kotlin.math.roundToInt

/** One large number with what it counts. */
data class Figure(
    val number: String,
    val unit: String?,
    val label: String,
) {
    companion object {
        fun count(
            number: Int,
            one: String,
            more: String = "${one}s",
        ) = Figure("$number", null, if (number == 1) one else more)

        /** [whole] leaves the minutes out once there are enough hours. */
        fun time(
            seconds: Int,
            label: String,
            whole: Boolean = false,
        ): Figure {
            val hours = seconds / HOUR
            return when {
                hours == 0 -> Figure("${seconds / MINUTE}", "min", label)
                whole && hours >= MANY_HOURS -> Figure("${(seconds.toDouble() / HOUR).roundToInt()}", "h", label)
                else -> Figure("$hours", "h ${seconds % HOUR / MINUTE}", label)
            }
        }

        private const val MINUTE = 60
        private const val HOUR = 3600
        private const val MANY_HOURS = 10
    }
}

/** One column of a row of them; [height] goes from 0 to 100. */
data class Column(
    val label: String,
    val value: String,
    val height: Int,
    val tip: String,
    val today: Boolean = false,
) {
    companion object {
        /** Scales so that [most] leaves room for the number above it. */
        fun height(
            value: Int,
            most: Int,
        ) = if (most == 0) 0 else value * FULL / most

        private const val FULL = 80
    }
}
