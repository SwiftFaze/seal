package dev.seal.domain

/** A name an exported file can be recognised by: a track's own name or one of its Ableton folders. */
data class TrackName(
    val trackId: Long,
    val name: String,
)

/** Decides which track an exported WAV belongs to, or that it is unclear and a person should say. */
object Matching {
    private const val LONG_ENOUGH = 3

    fun trackOf(
        fileName: String,
        names: List<TrackName>,
    ): Long? {
        val base = fileName.substringBeforeLast('.').trim().lowercase()
        return best(names) { startsAs(base, it) } ?: best(names) { mentions(base, it) }
    }

    /** The longest name that fits wins; two different tracks with equally good names is unclear. */
    private fun best(
        names: List<TrackName>,
        fits: (String) -> Boolean,
    ): Long? {
        val fitting = names.filter { it.name.isNotBlank() && fits(it.name.trim().lowercase()) }
        val longest = fitting.maxOfOrNull { it.name.trim().length } ?: return null
        return fitting
            .filter { it.name.trim().length == longest }
            .map { it.trackId }
            .distinct()
            .singleOrNull()
    }

    /** "AB122" and "Kiln-fixed" continue "AB12" and "Kiln"; "8455" does not continue "8". */
    private fun startsAs(
        base: String,
        name: String,
    ): Boolean {
        if (!base.startsWith(name)) return false
        val rest = base.removePrefix(name)
        return rest.isEmpty() || !rest.first().isLetterOrDigit() || isTakeNumber(rest, name)
    }

    private fun isTakeNumber(
        rest: String,
        name: String,
    ) = rest.length == 1 && rest.first().isDigit() && name.length > 1

    /** "restart - AB12" names AB12. Only for names with a digit: "mix" or "test" are ordinary words. */
    private fun mentions(
        base: String,
        name: String,
    ): Boolean {
        if (name.length < LONG_ENOUGH || name.none { it.isDigit() }) return false
        val at = base.indexOf(name)
        if (at < 0) return false
        val before = base.getOrNull(at - 1)
        val after = base.getOrNull(at + name.length)
        return listOfNotNull(before, after).none { it.isLetterOrDigit() }
    }
}
