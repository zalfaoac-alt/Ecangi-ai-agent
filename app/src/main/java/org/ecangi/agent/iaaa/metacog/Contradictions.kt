package org.ecangi.agent.iaaa.metacog

/** The checkable content of a claim. The model fills it in; the rules here decide what cannot be true together. */
sealed interface Content {
    val claim: String

    /** The same [subject] measured in the same [unit] lies in [low]..[high]. */
    data class Quantity(override val claim: String, val subject: String, val unit: String,
                        val low: Double, val high: Double) : Content {
        init { require(low.isFinite() && high.isFinite() && low <= high) { "Invalid range $low..$high" } }
    }

    data class Fact(override val claim: String, val subject: String, val holds: Boolean) : Content

    /** [first] is strictly before, below or less than [second] on one [scale]. */
    data class Order(override val claim: String, val scale: String, val first: String, val second: String) : Content
}

/** Finds sets of claims that cannot all be true. Different units are never compared, so they never contradict. */
object Contradictions {
    fun find(contents: List<Content>): Set<Set<String>> =
        quantities(contents.filterIsInstance<Content.Quantity>()) +
            facts(contents.filterIsInstance<Content.Fact>()) +
            orders(contents.filterIsInstance<Content.Order>())

    /** Records every contradiction found in [ledger] and returns them. */
    fun record(ledger: BeliefLedger, contents: List<Content>): Set<Set<String>> =
        find(contents).onEach { ledger.contradict(it) }

    private fun quantities(all: List<Content.Quantity>): Set<Set<String>> =
        all.groupBy { it.subject to it.unit }.values.flatMap { same ->
            pairs(same).filter { (a, b) -> a.high < b.low || b.high < a.low }.map { (a, b) -> setOf(a.claim, b.claim) }
        }.toSet()

    private fun facts(all: List<Content.Fact>): Set<Set<String>> =
        all.groupBy { it.subject }.values.flatMap { same ->
            pairs(same).filter { (a, b) -> a.holds != b.holds }.map { (a, b) -> setOf(a.claim, b.claim) }
        }.toSet()

    /** A circle in a strict order is impossible. For each step the shortest circle through it is reported. */
    private fun orders(all: List<Content.Order>): Set<Set<String>> =
        all.groupBy { it.scale }.values.flatMap { scale ->
            scale.mapNotNull { step -> path(scale, step.second, step.first)?.let { it + step.claim } }
        }.toSet()

    private fun path(steps: List<Content.Order>, from: String, to: String): Set<String>? {
        val reached = linkedMapOf(from to emptySet<String>())
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && to !in reached) {
            val here = queue.removeFirst()
            steps.filter { it.first == here && it.second !in reached }.forEach {
                reached[it.second] = reached.getValue(here) + it.claim
                queue.add(it.second)
            }
        }
        return reached[to]
    }

    private fun <T> pairs(list: List<T>): List<Pair<T, T>> =
        list.indices.flatMap { i -> (i + 1 until list.size).map { j -> list[i] to list[j] } }
}
