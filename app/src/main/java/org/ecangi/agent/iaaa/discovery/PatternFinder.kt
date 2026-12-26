package org.ecangi.agent.iaaa.discovery

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/** Two measured things that vary together. This is not a cause; which causes which is a question for an experiment. */
data class Relation(val first: String, val second: String, val strength: Double, val p: Double)

data class PatternReport(val confirmed: List<Relation>, val notConfirmed: List<Relation>, val pairsLookedAt: Int)

/**
 * Looks for relations of any shape, not only straight lines, with the distance correlation (Szekely, Rizzo and Bakirov,
 * Annals of Statistics 2007; compared in the tests with the package dcor 0.7, MIT).
 *
 * What is noticed in one half of the data counts only if it shows again in the other half, which is looked at once.
 */
class PatternFinder(private val level: Double = 0.05, private val carryOver: Int = 10) {
    init { require(level > 0 && level < 1 && carryOver in 1..MAX_CARRY) }

    fun find(columns: Map<String, List<Double>>, seed: Long): PatternReport {
        val size = columns.values.firstOrNull()?.size ?: 0
        require(columns.values.all { it.size == size && it.all(Double::isFinite) }) { "Columns must be complete" }
        require(size in MIN_ROWS..MAX_ROWS) { "Needs $MIN_ROWS to $MAX_ROWS rows" }
        val random = Random(seed)
        val rows = (0 until size).shuffled(random)
        val halves = listOf(rows.take(size / 2), rows.drop(size / 2))
        fun half(name: String, part: List<Int>) = part.map { columns.getValue(name)[it] }
        val names = columns.keys.toList()
        val pairs = names.indices.flatMap { i -> (i + 1 until names.size).map { names[i] to names[it] } }
        val noticed = pairs.map { (a, b) -> test(a to b, half(a, halves[0]), half(b, halves[0]), LOOKS, random) }
            .filter { it.p <= NOTICE }.sortedByDescending { it.strength }.take(carryOver)
        val again = noticed.map { r ->
            test(r.first to r.second, half(r.first, halves[1]), half(r.second, halves[1]), PROOFS, random)
        }
        val (yes, no) = again.partition { it.p <= level / noticed.size }
        return PatternReport(yes, no, pairs.size)
    }

    /** The chance that shuffled data look at least as related. */
    private fun test(pair: Pair<String, String>, x: List<Double>, y: List<Double>, shuffles: Int, r: Random): Relation {
        val a = centred(x)
        val b = centred(y)
        val same = x.indices.toList()
        val real = product(a, b, same)
        val asStrong = (1..shuffles).count { product(a, b, same.shuffled(r)) >= real }
        val strength = strength(a, b)
        // Without variation, or without a usable number, there is nothing to confirm.
        val p = if (strength > 0 && real.isFinite()) (1.0 + asStrong) / (1 + shuffles) else 1.0
        return Relation(pair.first, pair.second, strength, p)
    }

    companion object {
        private const val MIN_ROWS = 20
        private const val MAX_ROWS = 1_000
        private const val MAX_CARRY = 20
        private const val LOOKS = 99
        private const val PROOFS = 999
        private const val NOTICE = 0.1

        fun distanceCorrelation(x: List<Double>, y: List<Double>): Double {
            require(x.size == y.size && x.isNotEmpty())
            return strength(centred(x), centred(y))
        }

        private fun strength(a: Array<DoubleArray>, b: Array<DoubleArray>): Double {
            val same = a.indices.toList()
            val scale = sqrt(product(a, a, same) * product(b, b, same))
            return if (scale > 0) sqrt(product(a, b, same).coerceAtLeast(0.0) / scale) else 0.0
        }

        /** Distances between all pairs of values, minus the averages of row and column, plus the overall average. */
        private fun centred(raw: List<Double>): Array<DoubleArray> {
            // The strength does not depend on the scale; values near the largest possible number would overflow.
            val largest = raw.maxOf { abs(it) }
            val x = if (largest > 0) raw.map { it / largest } else raw
            val d = Array(x.size) { i -> DoubleArray(x.size) { j -> abs(x[i] - x[j]) } }
            val means = DoubleArray(x.size) { d[it].average() }
            val all = means.average()
            d.forEachIndexed { i, row -> row.indices.forEach { j -> row[j] += all - means[i] - means[j] } }
            return d
        }

        private fun product(a: Array<DoubleArray>, b: Array<DoubleArray>, order: List<Int>): Double {
            val o = order.toIntArray()
            var sum = 0.0
            for (i in a.indices) {
                val row = a[i]
                val other = b[o[i]]
                for (j in row.indices) sum += row[j] * other[o[j]]
            }
            return sum / (a.size.toDouble() * a.size)
        }
    }
}
