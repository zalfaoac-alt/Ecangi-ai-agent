package org.ecangi.agent.iaaa.metacog

/**
 * A causal diagram: arrows from cause to effect, without circles. [hidden] variables exist but were never measured.
 *
 * Definitions follow J. Pearl, "Causality" (2nd ed., 2009): d-separation by the moral graph of the ancestors, the
 * back-door and the front-door criterion. Results are compared in the tests with networkx 3.7 and pgmpy 1.1.2 (MIT).
 */
class CausalGraph(arrows: Collection<Pair<String, String>>, isolated: Set<String> = emptySet(),
                  val hidden: Set<String> = emptySet()) {
    val variables: Set<String> = arrows.flatMap { listOf(it.first, it.second) }.toSet() + isolated + hidden
    private val children = arrows.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    private val parents = arrows.groupBy({ it.second }, { it.first }).mapValues { it.value.toSet() }

    init {
        require(variables.none { it in descendants(it) }) {
            "A cause cannot be its own effect: the diagram has a circle."
        }
    }

    fun parentsOf(v: String): Set<String> = parents[v].orEmpty()

    fun descendants(v: String): Set<String> = reach(children[v].orEmpty(), children)

    private fun ancestorsAndSelf(of: Set<String>): Set<String> = reach(of, parents)

    private fun reach(from: Set<String>, next: Map<String, Set<String>>): Set<String> {
        val seen = LinkedHashSet(from)
        val queue = ArrayDeque(from)
        while (queue.isNotEmpty()) next[queue.removeFirst()].orEmpty().forEach { if (seen.add(it)) queue.add(it) }
        return seen
    }

    private fun arrowsWhere(keep: (String, String) -> Boolean): CausalGraph =
        CausalGraph(children.flatMap { (a, all) -> all.map { a to it } }.filter { (a, b) -> keep(a, b) },
            variables, hidden)

    /** True when knowing [given] makes [a] and [b] carry no information about each other. */
    fun separated(a: Set<String>, b: Set<String>, given: Set<String>): Boolean {
        val all = a + b + given
        all.forEach { require(it in variables) { "Unknown variable: $it" } }
        val relevant = ancestorsAndSelf(all)
        val links = HashMap<String, MutableSet<String>>()
        fun link(x: String, y: String) {
            links.getOrPut(x) { HashSet() }.add(y)
            links.getOrPut(y) { HashSet() }.add(x)
        }
        relevant.forEach { v ->
            val causes = parentsOf(v).toList()
            causes.forEach { link(it, v) }
            causes.forEachIndexed { i, x -> causes.drop(i + 1).forEach { y -> link(x, y) } }
        }
        val open = links.mapValues { (_, to) -> to - given }
        return reach(a - given, open).none { it in b - given }
    }

    /** Back-door criterion: [set] has no effect of [cause] in it and blocks every path that enters [cause]. */
    fun isBackdoorSet(cause: String, effect: String, set: Set<String>): Boolean =
        cause !in set && effect !in set && set.none { it in descendants(cause) } &&
            arrowsWhere { from, _ -> from != cause }.separated(setOf(cause), setOf(effect), set)

    /** The smallest measured sets that remove confounding; none when it takes more than [MAX_SET] variables. */
    fun backdoorSets(cause: String, effect: String): List<Set<String>> =
        smallest(variables - hidden - descendants(cause) - cause - effect) { isBackdoorSet(cause, effect, it) }

    /** Front-door criterion: [set] carries the whole effect and is itself free of confounding, given [cause]. */
    fun isFrontdoorSet(cause: String, effect: String, set: Set<String>): Boolean {
        if (set.isEmpty() || cause in set || effect in set) return false
        val carriesAll = effect !in arrowsWhere { from, to -> from !in set && to !in set }.descendants(cause)
        val cleanStart = arrowsWhere { from, _ -> from != cause }.separated(setOf(cause), set, emptySet())
        return carriesAll && cleanStart &&
            arrowsWhere { from, _ -> from !in set }.separated(set, setOf(effect), setOf(cause))
    }

    fun frontdoorSets(cause: String, effect: String): List<Set<String>> =
        smallest(variables - hidden - cause - effect) { isFrontdoorSet(cause, effect, it) }

    private fun smallest(candidates: Set<String>, valid: (Set<String>) -> Boolean): List<Set<String>> {
        val found = ArrayList<Set<String>>()
        var level = listOf(emptySet<String>())
        val sorted = candidates.sorted()
        repeat(MAX_SET + 1) {
            val open = level.filter { set -> found.none { set.containsAll(it) } }
            found += open.filter(valid)
            level = open.filter { it !in found }
                .flatMap { set -> sorted.filter { v -> set.all { it < v } }.map { set + it } }
        }
        return found
    }

    companion object { const val MAX_SET = 4 }
}
