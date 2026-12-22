package org.ecangi.agent.iaaa.orchestra

/**
 * How well each source was searched for each step. "Nothing matches" may be said only of a step that every source
 * really searched to the end; anything else is an incomplete search and is reported as one.
 */
internal class Coverage(private val steps: Int) {
    private val rows = List(steps) { linkedMapOf<String, String>() }

    @Synchronized fun set(step: Int, source: String, state: String) { rows[step][source] = state }

    @Synchronized fun setAll(source: String, state: String) = rows.forEach { it[source] = state }

    /** A source that broke off: only the steps it had not finished take the reason. */
    @Synchronized fun setMissing(source: String, state: String) = rows.forEach { it.putIfAbsent(source, state) }

    @Synchronized fun gaps(step: Int): Map<String, String> = rows[step].filterValues { it != SEARCHED }

    fun complete(step: Int): Boolean = gaps(step).isEmpty()

    fun failed(step: Int): Boolean = gaps(step).values.any { it !in CHOSEN }

    fun anyFailed(): Boolean = (0 until steps).any(::failed)

    /** One word per source for the whole search: the first gap, or SEARCHED. */
    @Synchronized fun summary(): Map<String, String> = rows.flatMap { it.keys }.distinct()
        .associateWith { source -> rows.mapNotNull { it[source] }.firstOrNull { it != SEARCHED } ?: SEARCHED }

    companion object {
        const val SEARCHED = "SEARCHED"
        const val OFF = "SWITCHED_OFF"
        const val NOT_ASKED = "NOT_ASKED"
        const val NOT_NEEDED = "NOT_NEEDED"
        const val NO_TOPIC = "NO_TOPIC_GIVEN"
        const val MORE = "MORE_PAGES_NOT_READ"
        const val NO_CATALOG = "APP_LIST_UNAVAILABLE"
        const val SLOW = "TIME_LIMIT"
        /** Gaps by choice or by design: nothing broke. */
        private val CHOSEN = setOf(SEARCHED, OFF, NOT_ASKED, NOT_NEEDED, NO_TOPIC, MORE)
    }
}
