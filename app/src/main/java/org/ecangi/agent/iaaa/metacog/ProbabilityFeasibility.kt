package org.ecangi.agent.iaaa.metacog

import kotlin.math.abs

/** A positive certificate (a joint distribution) is required; infeasible or exhausted searches abstain.
 * Conditional constraints are linear: lo*P(given) <= P(event,given) <= hi*P(given).
 * No additional conditional independence or causal identification is inferred by this observational check.
 */
internal class ProbabilityFeasibility(names: Set<String>, private val facts: List<ProbabilityFact>) {
    private val cells = names.sorted().fold(listOf(emptyMap<String, Int>())) { rows, name ->
        rows.flatMap { row -> (0..1).map { row + (name to it) } }
    }
    private val constraints = mutableListOf<DoubleArray>()
    private val limits = mutableListOf<Double>()
    private var witness: DoubleArray? = null
    private var remaining = MAX_SOLVES
    private var work = MAX_TABLEAU_WORK
    private val support = mutableMapOf<Event, Support>()

    enum class Support { POSSIBLE, IMPOSSIBLE, UNKNOWN }

    init {
        add(DoubleArray(cells.size) { 1.0 }, 1.0)
        add(DoubleArray(cells.size) { -1.0 }, -1.0)
        facts.forEach { fact ->
            val denominator = indicator(fact.given)
            val numerator = indicator(fact.event + fact.given)
            add(DoubleArray(cells.size) { numerator[it] - fact.upper * denominator[it] }, 0.0)
            add(DoubleArray(cells.size) { fact.lower * denominator[it] - numerator[it] }, 0.0)
        }
    }

    private fun indicator(event: Event) = DoubleArray(cells.size) { i ->
        if (event.all { (name, value) -> cells[i][name] == value }) 1.0 else 0.0
    }

    private fun add(row: DoubleArray, bound: Double) {
        constraints.add(row)
        limits.add(bound)
    }

    fun feasible(): Boolean {
        witness = solve(DoubleArray(cells.size))
        return witness != null
    }

    fun possible(event: Event): Boolean = support(event) == Support.POSSIBLE

    fun support(event: Event): Support {
        if (event.isEmpty()) return Support.POSSIBLE
        return support.getOrPut(event) {
            if (explicitlyImpossible(event)) return@getOrPut Support.IMPOSSIBLE
            val target = indicator(event)
            val current = witness
            if (current != null && dot(target, current) > TOLERANCE) Support.POSSIBLE
            else {
                val candidate = solve(target)
                when {
                    candidate == null -> Support.UNKNOWN
                    dot(target, candidate) > TOLERANCE -> Support.POSSIBLE
                    else -> Support.UNKNOWN
                }
            }
        }
    }

    private fun explicitlyImpossible(event: Event): Boolean = facts.any { fact ->
        val excludes = fact.lower == 1.0 && fact.event.any { (k, v) -> event[k] != null && event[k] != v }
        val includes = fact.upper == 0.0 && fact.event.all { (k, v) -> event[k] == v }
        fact.given.isEmpty() && (excludes || includes)
    }

    private fun solve(objective: DoubleArray): DoubleArray? {
        val candidate = if (remaining-- > 0) BoundedSimplex(constraints, limits, objective, ::charge).solution()
            else null
        return candidate?.takeIf { values ->
            values.all { it.isFinite() && it >= -TOLERANCE } &&
                constraints.indices.all { dot(constraints[it], values) <= limits[it] + TOLERANCE }
        }
    }

    private fun charge(cells: Int): Boolean {
        work -= cells
        return work >= 0
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }

    companion object {
        private const val TOLERANCE = 1e-8
        private const val MAX_SOLVES = 32
        private const val MAX_TABLEAU_WORK = 20_000_000
    }
}

/**
 * Bounded two-phase tableau simplex, standard artificial-variable construction.
 * Algorithm reference: Stanford Notebook/KACTL Simplex.h (MIT),
 * https://github.com/kth-competitive-programming/kactl/blob/main/content/numerical/Simplex.h
 * Kotlin implementation of the mathematical method; no dependency/JNI/network.
 * The caller rechecks every primal constraint; null on numerical instability or work limit.
 */
private class BoundedSimplex(a: List<DoubleArray>, b: List<Double>, c: DoubleArray,
                             private val charge: (Int) -> Boolean) {
    private val m = b.size
    private val n = c.size
    private val basis = IntArray(m) { n + it }
    private val free = IntArray(n + 1) { if (it == n) -1 else it }
    private val d = Array(m + 2) { DoubleArray(n + 2) }
    private var pivots = 0

    init {
        for (i in 0 until m) {
            a[i].copyInto(d[i])
            d[i][n] = -1.0
            d[i][n + 1] = b[i]
        }
        for (j in 0 until n) d[m][j] = -c[j]
        d[m + 1][n] = 1.0
    }

    private fun pivot(r: Int, s: Int): Boolean {
        if (++pivots > MAX_PIVOTS || !charge((m + 2) * (n + 2)) || abs(d[r][s]) < EPS) return false
        val inv = 1.0 / d[r][s]
        for (i in d.indices) if (i != r) {
            val scale = d[i][s] * inv
            if (scale != 0.0) for (j in d[i].indices) if (j != s) d[i][j] -= d[r][j] * scale
            d[i][s] = -scale
        }
        for (j in d[r].indices) if (j != s) d[r][j] *= inv
        d[r][s] = inv
        val previous = basis[r]
        basis[r] = free[s]
        free[s] = previous
        return d[r].all { it.isFinite() }
    }

    private fun entering(objective: Int, artificial: Boolean): Int? =
        free.indices.filter { artificial || free[it] != -1 }
            .filter { d[objective][it] < -EPS }.minByOrNull { free[it] }

    private fun leaving(s: Int): Int? {
        val eligible = basis.indices.filter { d[it][s] > EPS }
        val minimum = eligible.minOfOrNull { d[it][n + 1] / d[it][s] } ?: return null
        return eligible.filter { d[it][n + 1] / d[it][s] <= minimum + EPS }.minByOrNull { basis[it] }
    }

    private fun phase(objective: Int, artificial: Boolean): Boolean {
        while (true) {
            val s = entering(objective, artificial) ?: return true
            val r = leaving(s)
            if (r == null || !pivot(r, s)) return false
        }
    }

    fun solution(): DoubleArray? {
        val r = basis.indices.minBy { d[it][n + 1] }
        val ready = d[r][n + 1] >= -EPS || initialise(r)
        if (!ready || !phase(m, false)) return null
        val x = DoubleArray(n)
        basis.indices.filter { basis[it] in 0 until n }.forEach { x[basis[it]] = d[it][n + 1] }
        return x
    }

    private fun initialise(r: Int): Boolean {
        if (!pivot(r, n) || !phase(m + 1, true) || abs(d[m + 1][n + 1]) > EPS) return false
        val artificialRow = basis.indexOf(-1)
        val s = if (artificialRow >= 0) free.indices.filter { abs(d[artificialRow][it]) > EPS }
            .minByOrNull { free[it] } else null
        return s == null || pivot(artificialRow, s)
    }

    companion object {
        private const val EPS = 1e-10
        private const val MAX_PIVOTS = 512
    }
}
