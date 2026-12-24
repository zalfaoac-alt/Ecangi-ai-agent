package org.ecangi.agent.iaaa.learning

import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Which observations were ever counted: all of them, for good (audit AL-01-R3). Eagle numbers its observations from 1
 * in each run of the app, so a whole run is remembered as a few number ranges, whatever its length. Names of any other
 * form (from before this rule) are remembered one by one.
 *
 * [what] keeps what each of them said, so two phones' records are joined name by name and every count is the number of
 * different observations. One counted before this rule has a name at most, and stands only in the day's count.
 */
data class CountedIds(val runs: Map<String, List<IntRange>> = emptyMap(), val others: Set<String> = emptySet(),
                      val what: Map<Said, CountedIds> = emptyMap()) {
    /** What an observation said, without its name. Many say the same, so they share one entry. */
    data class Said(val day: LocalDate, val part: DayPart, val outcomes: Map<String, Outcome>)

    val size: Int get() = others.size + runs.values.sumOf { ranges -> ranges.sumOf { it.last - it.first + 1 } }

    operator fun contains(id: String): Boolean =
        numbered(id)?.let { (run, n) -> runs[run].orEmpty().any { n in it } } ?: (id in others)

    operator fun plus(ids: Iterable<String>): CountedIds {
        val (own, foreign) = ids.partition { numbered(it) != null }
        val added = own.mapNotNull(::numbered).groupBy({ it.first }, { it.second..it.second })
        return union(listOf(this, CountedIds(added, foreign.toSet()))).copy(what = what)
    }

    /** Counts [fresh], remembering what each one said. */
    fun counting(fresh: List<Observation>): CountedIds {
        val said = fresh.groupBy({ it.said() }, { it.id }).mapValues { (_, ids) -> CountedIds() + ids }
        return (this + fresh.map { it.id }).let { it.copy(what = joined(what, said)) }
    }

    /** Refuses two records that tell different things about one observation: no true copy of his memory does. */
    fun join(o: CountedIds): CountedIds = union(listOf(this, o)).copy(what = joined(what, o.what)).also {
        require(it.consistent()) { "two records of one observation differ" }
    }

    /** Each name says one thing, and only what was counted says anything. */
    fun consistent(): Boolean {
        val said = union(what.values)
        return what.values.sumOf { it.size } == said.size && union(listOf(this, said)) == copy(what = emptyMap())
    }

    private fun joined(a: Map<Said, CountedIds>, b: Map<Said, CountedIds>) =
        a + b.mapValues { (said, ids) -> a[said]?.let { union(listOf(it, ids)) } ?: ids }

    /** The counts made of everything whose content is known. */
    fun days(): Map<LocalDate, LearningDay> = what.entries.groupBy { it.key.day }.mapValues { (_, all) ->
        all.fold(LearningDay()) { sum, (said, ids) -> sum + LearningDay.of(said.part, said.outcomes, ids.size) }
    }

    companion object {
        internal val RUN = Regex("[0-9a-f-]{36}")
        private val NUMBERED = Regex("(${RUN.pattern})#([1-9][0-9]{0,8})")
        private val run = UUID.randomUUID().toString()
        private val last = AtomicInteger()

        /** The name of a new observation. A number is never used twice in a run, and no two runs share a name. */
        fun next(): String = "$run#${last.incrementAndGet()}"

        private fun numbered(id: String): Pair<String, Int>? =
            NUMBERED.matchEntire(id)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

        /** The names of all of them, without what they said. */
        fun union(all: Collection<CountedIds>) = CountedIds(
            all.flatMap { it.runs.entries }.groupBy({ it.key }, { it.value }).mapValues { merged(it.value.flatten()) },
            all.flatMapTo(mutableSetOf()) { it.others })

        /** Sorted, and ranges that touch or overlap become one. */
        internal fun merged(ranges: List<IntRange>): List<IntRange> {
            val done = mutableListOf<IntRange>()
            for (r in ranges.sortedBy { it.first }) {
                val before = done.lastOrNull()
                if (before == null || r.first > before.last + 1) done += r
                else done[done.lastIndex] = before.first..maxOf(before.last, r.last)
            }
            return done
        }
    }
}
