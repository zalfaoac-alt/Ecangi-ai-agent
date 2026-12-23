package org.ecangi.agent.iaaa.learning

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Which observations were ever counted: all of them, for good (audit AL-01-R3). Eagle numbers its observations from 1
 * in each run of the app, so a whole run is remembered as a few number ranges, whatever its length. Names of any other
 * form (from before this rule) are remembered one by one.
 */
data class CountedIds(val runs: Map<String, List<IntRange>> = emptyMap(), val others: Set<String> = emptySet()) {
    operator fun contains(id: String): Boolean =
        numbered(id)?.let { (run, n) -> runs[run].orEmpty().any { n in it } } ?: (id in others)

    operator fun plus(ids: Iterable<String>): CountedIds {
        val (own, foreign) = ids.partition { numbered(it) != null }
        val added = own.mapNotNull(::numbered).groupBy({ it.first }, { it.second..it.second })
        return join(CountedIds(added, foreign.toSet()))
    }

    fun join(o: CountedIds) = CountedIds(
        (runs.keys + o.runs.keys).associateWith { merged(runs[it].orEmpty() + o.runs[it].orEmpty()) },
        others + o.others)

    companion object {
        internal val RUN = Regex("[0-9a-f-]{36}")
        private val NUMBERED = Regex("(${RUN.pattern})#([1-9][0-9]{0,8})")
        private val run = UUID.randomUUID().toString()
        private val last = AtomicInteger()

        /** The name of a new observation. A number is never used twice in a run, and no two runs share a name. */
        fun next(): String = "$run#${last.incrementAndGet()}"

        private fun numbered(id: String): Pair<String, Int>? =
            NUMBERED.matchEntire(id)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

        /** Sorted, and ranges that touch or overlap become one. */
        internal fun merged(ranges: List<IntRange>): List<IntRange> =
            ranges.sortedBy { it.first }.fold(emptyList()) { done, r ->
                val before = done.lastOrNull()
                if (before == null || r.first > before.last + 1) done + listOf(r)
                else done.dropLast(1) + listOf(before.first..maxOf(before.last, r.last))
            }
    }
}
