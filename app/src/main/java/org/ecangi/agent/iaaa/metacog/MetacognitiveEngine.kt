package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** One finished line of thought. [family] names who answered; answers of one family share their mistakes. */
data class PathAnswer(val answer: String, val family: String, val assumptions: List<String> = emptyList())

fun interface PathRunner { suspend fun run(strategy: Strategy, attempt: Int): PathAnswer? }

/** [decisive]: this check alone settles whether the answer is right (a recalculation, a test), not merely plausible. */
data class Check(val passed: Boolean, val decisive: Boolean, val evidence: String)

/** Judges an answer by something other than the model's opinion. Null: it cannot judge this one. */
fun interface AnswerChecker { suspend fun check(answer: String): Check? }

enum class Verdict {
    /** A decisive check passed. */
    VERIFIED,
    /** Enough separate paths agree. That is agreement, not proof, and is reported as such. */
    AGREED,
    /** The paths disagree and nothing decided between them. */
    DISPUTED,
    /** One answer without enough support; a source or a check is needed before relying on it. */
    NEEDS_EVIDENCE,
    /** Every answer was refuted, or none came. */
    NO_ANSWER,
    STOPPED,
}

data class PathRecord(val strategy: Strategy, val key: String?, val family: String?, val note: String)

data class Finding(val verdict: Verdict, val answer: String?, val confidence: Double?, val alternatives: List<String>,
                   val assumptions: List<String>, val evidence: String?, val paths: List<PathRecord>)

/**
 * Thinks about how to think: picks the method for the kind of question, tries separate paths one at a time, checks
 * each new answer once by independent means, and stops as soon as more thinking would not change the outcome.
 *
 * Combined from Adaptive-Consistency (when to stop), verifier-guided search (a check outranks any vote) and dependence
 * of errors (equal answers of one model are discounted). A refuted answer is out, however many paths repeat it.
 */
class MetacognitiveEngine(
    private val runner: PathRunner,
    private val checker: AnswerChecker = AnswerChecker { null },
    private val book: StrategyBook = StrategyBook(),
    private val sharedError: Double = Agreement.DEFAULT_SHARED_ERROR,
    private val pathTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val stopped: () -> Boolean = { false },
) {
    suspend fun solve(task: TaskProfile, effort: Effort = ThinkingPlan.effort(task)): Finding {
        val run = Run(task, effort)
        val order = book.order(task.kind)
        var n = 0
        while (n < effort.maxPaths && !stopped() && !run.settled()) {
            run.step(order[n % order.size], n / order.size)
            n++
        }
        return run.finding(stopped())
    }

    private class Cluster(val key: String, val first: PathAnswer) {
        val families = HashMap<String, Int>()
        val strategies = ArrayList<Strategy>()
        val assumptions = LinkedHashSet<String>()
        var check: Check? = null
        val refuted get() = check?.let { !it.passed && it.decisive } ?: false
        val proven get() = check?.let { it.passed && it.decisive } ?: false
    }

    private inner class Run(val task: TaskProfile, val effort: Effort) {
        val clusters = LinkedHashMap<String, Cluster>()
        val paths = ArrayList<PathRecord>()

        suspend fun step(strategy: Strategy, attempt: Int) {
            val reply = guarded { runner.run(strategy, attempt) }
            val key = reply?.let { AnswerKey.of(it.answer) }
            when {
                stopped() -> paths.add(PathRecord(strategy, null, reply?.family, "arrived after stop"))
                reply == null || key == null ->
                    paths.add(PathRecord(strategy, null, reply?.family, "no usable answer"))
                else -> add(strategy, key, reply)
            }
        }

        /** Whatever arrives after Stop, an answer or a check, changes no verdict and teaches nothing. */
        private suspend fun add(strategy: Strategy, key: String, reply: PathAnswer) {
            val fresh = key !in clusters
            val cluster = clusters.getOrPut(key) { Cluster(key, reply) }
            cluster.families.merge(reply.family, 1, Int::plus)
            cluster.strategies.add(strategy)
            cluster.assumptions.addAll(reply.assumptions)
            paths.add(PathRecord(strategy, key, reply.family, "answered"))
            val check = if (fresh) guarded { checker.check(reply.answer) } else cluster.check
            if (!stopped()) {
                cluster.check = check
                check?.takeIf { it.decisive }?.let { book.record(task.kind, strategy, it.passed) }
            }
        }

        fun settled() = clusters.values.any { it.proven } ||
            ranked().isNotEmpty() && confidence() >= effort.confidence

        /** Refuted answers are out; a partial check that failed puts its answer behind the others. */
        private fun ranked(): List<Cluster> = clusters.values.filter { !it.refuted }
            .sortedWith(compareByDescending<Cluster> { it.proven }.thenBy { it.check?.passed == false }
                .thenByDescending { votes(it) })

        private fun votes(c: Cluster?) = c?.let { Agreement.effectiveVotes(it.families.values, sharedError) } ?: 0.0

        private fun confidence(): Double {
            val first = votes(ranked().first())
            val rival = ranked().drop(1).maxOfOrNull { votes(it) } ?: 0.0
            return if (first > rival) Agreement.confidence(first, rival) else EVEN
        }

        fun finding(stop: Boolean): Finding {
            // Revocation wins at publication, even if a decisive check finished just before Stop.
            if (stop) return Finding(Verdict.STOPPED, null, null, emptyList(), emptyList(), null, paths.toList())
            val left = ranked()
            val best = left.firstOrNull()
            val sure = if (best == null) 0.0 else confidence()
            val verdict = when {
                best?.proven == true -> Verdict.VERIFIED
                best == null -> Verdict.NO_ANSWER
                task.kind == TaskKind.FACT || best.check?.passed == false -> Verdict.NEEDS_EVIDENCE
                sure >= effort.confidence -> Verdict.AGREED
                left.size > 1 -> Verdict.DISPUTED
                else -> Verdict.NEEDS_EVIDENCE
            }
            // A confidence is only stated where it was calculated from votes; a proof or a lone fact has none.
            val stated = sure.takeIf { verdict == Verdict.AGREED || verdict == Verdict.DISPUTED }
            return Finding(verdict, best?.first?.answer, stated, left.drop(1).map { it.first.answer },
                best?.assumptions.orEmpty().toList(), best?.check?.evidence, paths.toList())
        }
    }

    /** One outside step, bounded in time. A failure is a missing answer, not a wrong one. Cancelling still cancels. */
    private suspend fun <T : Any> guarded(block: suspend () -> T?): T? = try {
        withTimeoutOrNull(pathTimeoutMs) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 90_000L
        const val EVEN = 0.5
    }
}
