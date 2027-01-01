package org.ecangi.agent.iaaa.metacog

/** OBSERVED needs a named source. ASSUMED is taken for the sake of the argument. INFERRED follows from other claims. */
enum class Basis { OBSERVED, ASSUMED, INFERRED }

enum class Standing {
    /** Rests on sourced observations alone, and no equally sourced evidence speaks against it. */
    ESTABLISHED,
    /** Holds only as long as the listed assumptions hold. */
    CONDITIONAL,
    /** Every way to support it runs into sourced evidence that contradicts it. */
    DISPUTED,
    /** Nothing supports it, or what supported it was withdrawn. */
    UNSUPPORTED,
    /** Too many combinations to examine completely; never presented as established. */
    UNRESOLVED,
}

data class Claim(val id: String, val statement: String, val basis: Basis, val source: String? = null)

/** [assumptions]: each set is one sufficient set of assumptions. [opposedBy]: observations that speak against it. */
data class Judgement(val standing: Standing, val assumptions: List<Set<String>> = emptyList(),
                     val opposedBy: Set<String> = emptySet())

/**
 * What Eagle holds, why, and what falls when a reason falls. An assumption-based truth maintenance system
 * (J. de Kleer, "An assumption-based TMS", Artificial Intelligence 28, 1986): every claim carries the smallest sets of
 * roots (observations and assumptions) it follows from, so withdrawing one root changes exactly what rested on it.
 *
 * The addition for Eagle: observations and assumptions weigh differently. An assumption never defeats an observation,
 * and two sourced observations that clash are both reported as disputed instead of one winning silently.
 */
class BeliefLedger(private val maxSupports: Int = DEFAULT_MAX_SUPPORTS) {
    private data class Rule(val conclusion: String, val premises: Set<String>)

    private val claims = LinkedHashMap<String, Claim>()
    private val rules = LinkedHashSet<Rule>()
    private val conflicts = LinkedHashSet<Set<String>>()
    private var cache: Labels? = null

    fun observe(id: String, statement: String, source: String) {
        require(source.isNotBlank()) { "An observation needs a source; without one it is an assumption." }
        put(Claim(id, statement, Basis.OBSERVED, source))
    }

    fun assume(id: String, statement: String) = put(Claim(id, statement, Basis.ASSUMED))

    /** [premises] together are enough for [id]. Calling it again with other premises adds an independent reason. */
    fun infer(id: String, statement: String, premises: Set<String>) {
        require(premises.isNotEmpty()) { "A conclusion without premises is an assumption." }
        require(id !in premises) { "A claim cannot be its own reason." }
        premises.forEach { require(it in claims) { "Unknown premise: $it" } }
        val known = claims[id]
        if (known?.basis != Basis.INFERRED) put(Claim(id, statement, Basis.INFERRED))
        else require(known.statement == statement) { "$id already says something else; its reasons cannot be shared." }
        rules.add(Rule(id, premises))
        cache = null
    }

    /** These claims cannot all be true together. */
    fun contradict(ids: Set<String>) {
        require(ids.isNotEmpty())
        ids.forEach { require(it in claims) { "Unknown claim: $it" } }
        conflicts.add(ids)
        cache = null
    }

    /** Withdraws a root, or every reason of a conclusion. Returns the claims whose standing changed. */
    fun withdraw(id: String): Map<String, Judgement> {
        val before = claims.keys.associateWith { judge(it) }
        val claim = requireNotNull(claims[id]) { "Unknown claim: $id" }
        if (claim.basis == Basis.INFERRED) rules.removeAll { it.conclusion == id } else withdrawn.add(id)
        cache = null
        return claims.keys.associateWith { judge(it) }.filter { (key, now) -> before[key] != now }
    }

    fun claims(): List<Claim> = claims.values.toList()

    fun judge(id: String): Judgement {
        require(id in claims) { "Unknown claim: $id" }
        val labels = cache ?: Labels(this).also { cache = it }
        return labels.judge(id)
    }

    private val withdrawn = HashSet<String>()

    private fun put(claim: Claim) {
        require(claim.id !in claims) { "Claim ${claim.id} already exists; withdraw it and use a new id." }
        claims[claim.id] = claim
        cache = null
    }

    /** One complete calculation of all supports; thrown away on every change. */
    private class Labels(ledger: BeliefLedger) {
        private val observed = ledger.claims.values.filter { it.basis == Basis.OBSERVED }.map { it.id }.toSet()
        private val limit = ledger.maxSupports
        private var complete = true
        private val supports = HashMap<String, List<Set<String>>>()
        private val impossible: List<Set<String>>

        init {
            ledger.claims.values.filter { it.basis != Basis.INFERRED && it.id !in ledger.withdrawn }
                .forEach { supports[it.id] = listOf(setOf(it.id)) }
            var changed = true
            while (changed && complete) changed = ledger.rules.map { apply(it) }.any { it }
            impossible = smallest(ledger.conflicts.flatMap { joint(it) })
        }

        private fun apply(rule: Rule): Boolean {
            val old = supports[rule.conclusion].orEmpty()
            val new = smallest(old + joint(rule.premises))
            supports[rule.conclusion] = new
            return new.toSet() != old.toSet()
        }

        /** Every smallest way to hold all [ids] at once. */
        private fun joint(ids: Set<String>): List<Set<String>> =
            ids.fold(listOf(emptySet())) { ways, id ->
                val own = supports[id].orEmpty()
                if (ways.size.toLong() * own.size > limit) complete = false
                if (complete) smallest(ways.flatMap { way -> own.map { way + it } }) else emptyList()
            }

        private fun smallest(sets: List<Set<String>>): List<Set<String>> {
            val kept = ArrayList<Set<String>>()
            sets.distinct().sortedBy { it.size }.forEach { s -> if (kept.none { s.containsAll(it) }) kept.add(s) }
            if (kept.size > limit) complete = false
            return kept
        }

        /** The sourced evidence that defeats [way]: what remains of an impossible set once [way] is granted. */
        private fun opposition(way: Set<String>): Set<String>? =
            impossible.filter { set -> set.any { it in way } }.map { it - way }.firstOrNull { observed.containsAll(it) }

        fun judge(id: String): Judgement {
            val ways = supports[id].orEmpty()
            val standing = ways.filter { opposition(it) == null }
            val onSources = standing.any { observed.containsAll(it) }
            return when {
                !complete -> Judgement(Standing.UNRESOLVED)
                ways.isEmpty() -> Judgement(Standing.UNSUPPORTED)
                onSources -> Judgement(Standing.ESTABLISHED)
                standing.isNotEmpty() -> Judgement(Standing.CONDITIONAL, smallest(standing.map { it - observed }))
                else -> Judgement(Standing.DISPUTED, opposedBy = ways.flatMap { opposition(it).orEmpty() }.toSet())
            }
        }
    }

    private companion object { const val DEFAULT_MAX_SUPPORTS = 256 }
}
