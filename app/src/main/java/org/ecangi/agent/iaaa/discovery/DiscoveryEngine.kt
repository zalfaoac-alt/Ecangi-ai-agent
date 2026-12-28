package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

enum class Outcome {
    /** The change helps. [Finding.atLeast] says by how much at the least. */
    SUPPORTED,
    /** It helps, but by less than what was said to matter. */
    TOO_SMALL,
    /** Whatever it does, it does not reach the gain that was predicted. */
    REFUTED,
    /** The trials do not decide. This is a result, not a failure. */
    INCONCLUSIVE,
    /** No prediction, no experiment, or the experiment kept failing. */
    NOT_TESTED,
}

data class Finding(val hypothesis: Hypothesis, val outcome: Outcome, val trials: Int, val failedTrials: Int,
                   val meanGain: Double?, val atLeast: Double?, val capitalFor: Double, val capitalAgainst: Double) {
    /** Worth of a finding: the gain that is certain, times how much it matters. Nothing uncertain has a worth. */
    val worth get() = if (outcome == Outcome.SUPPORTED) (atLeast ?: 0.0) * hypothesis.importance else 0.0
}

data class DiscoveryReport(val findings: List<Finding>, val trialsUsed: Int, val stopped: Boolean,
                           val falseShare: Double)

/** [falseShare]: largest expected share of false ones among the findings. [trials]: for all hypotheses together. */
data class DiscoveryPlan(val trials: Int, val falseShare: Double = 0.05, val trialsEach: Int = 2_000,
                         val trialTimeoutMs: Long = 10_000) {
    init {
        require(trials > 0 && trialsEach > 0 && trialTimeoutMs > 0)
        require(falseShare > 0 && falseShare < 1)
    }
}

/**
 * Tries to refute ideas instead of collecting support for them, as in POPPER (arXiv 2502.09858), and keeps the share of
 * false findings bounded over all ideas together. Trials go half to the idea with the best evidence so far and half to
 * the least tried one. This may use everything seen so far without harming the guarantee.
 *
 * It ends at a report. It changes nothing, calls no model and opens no connection.
 */
class DiscoveryEngine(private val plan: DiscoveryPlan, private val stopped: () -> Boolean = { false }) {

    suspend fun run(ideas: Map<Hypothesis, Experiment?>, seed: Long): DiscoveryReport {
        // Freeze the declared experiment and provenance before the first suspending trial.
        // A caller-owned map or source list may otherwise change while an experiment is running.
        val declared = ideas.entries.map { (hypothesis, experiment) ->
            hypothesis.copy(sources = hypothesis.sources.toList()) to experiment
        }
        require(declared.map { it.first.id }.toSet().size == declared.size) { "Two hypotheses share an id" }
        val testable = declared.filter { (h, experiment) -> h.prediction != null && experiment != null }
        val tracks = testable.mapIndexed { i, (h, experiment) -> Track(h, i, checkNotNull(experiment)) }
        var used = 0
        while (used < plan.trials && !stopped()) {
            val next = choose(tracks.filter { it.open(tracks.size) }, used) ?: break
            next.step(seed)
            used++
        }
        return report(declared.map { it.first }.toSet(), tracks, used)
    }

    private fun choose(open: List<Track>, turn: Int): Track? =
        if (turn % 2 == 0) open.minByOrNull { it.tries } else open.maxByOrNull { it.supports.capital }

    private fun report(all: Set<Hypothesis>, tracks: List<Track>, used: Int): DiscoveryReport {
        val helps = FalseDiscovery.select(tracks.associate { it.hypothesis.id to it.supports.capital }, plan.falseShare)
        val fails = FalseDiscovery.select(tracks.associate { it.hypothesis.id to it.opposes.capital }, plan.falseShare)
        val byId = tracks.associateBy { it.hypothesis.id }
        // Bounds of the selected only: the level is lowered by the share selected (e-BY, Xu, Wang and Ramdas, 2022).
        val needed = if (helps.isEmpty()) Double.MAX_VALUE else tracks.size / (plan.falseShare * helps.size)
        val findings = all.map { h ->
            byId[h.id]?.finding(h.id in helps, h.id in fails, needed)
                ?: Finding(h, Outcome.NOT_TESTED, 0, 0, null, null, 1.0, 1.0)
        }
        return DiscoveryReport(findings.sortedByDescending { it.worth }, used, stopped(), plan.falseShare)
    }

    private inner class Track(val hypothesis: Hypothesis, val stream: Int, val experiment: Experiment) {
        val supports = BettingEvidence(NO_GAIN)
        val opposes = BettingEvidence(1 - scaled(checkNotNull(hypothesis.prediction).minimumGain))
        private val ladder = List(STEPS) { BettingEvidence(scaled(it.toDouble() / STEPS)) }
        private var total = 0.0
        private var measured = 0
        private var failed = 0
        private var failedInARow = 0
        var tries = 0
            private set
        val broken get() = failedInARow >= GIVE_UP_AFTER

        /** Settled when no result of the other hypotheses could take the decision back. */
        fun open(among: Int): Boolean {
            val settled = maxOf(supports.capital, opposes.capital) >= among / plan.falseShare
            return !settled && !broken && tries < plan.trialsEach
        }

        /** A result that arrives after Stop is left out: the work was done, but nothing new is concluded from it. */
        suspend fun step(seed: Long) {
            val trial = attempt(TrialSeeds.of(seed, stream, tries))?.takeIf { it.valid }
            tries++
            if (!stopped()) take(trial)
        }

        /**
         * A trial without a result may be missing because of what it would have shown. It therefore counts as the worst
         * case for every conclusion: as a full loss against "it helps" and as a full gain against "it does not".
         */
        private fun take(trial: Trial?) {
            if (trial == null) {
                failed++
                failedInARow++
            } else {
                measured++
                failedInARow = 0
                total += trial.gain
            }
            val least = trial?.let { scaled(it.gain) } ?: 0.0
            val most = trial?.let { scaled(it.gain) } ?: 1.0
            supports.add(least)
            opposes.add(1 - most)
            ladder.forEach { it.add(least) }
        }

        private suspend fun attempt(seed: Long): Trial? = try {
            withTimeoutOrNull(plan.trialTimeoutMs) { experiment.trial(seed) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        fun finding(helps: Boolean, fails: Boolean, needed: Double): Finding {
            val outcome = when {
                measured == 0 || broken -> Outcome.NOT_TESTED
                helps -> if (fails) Outcome.TOO_SMALL else Outcome.SUPPORTED
                fails -> Outcome.REFUTED
                else -> Outcome.INCONCLUSIVE
            }
            val sure = outcome == Outcome.SUPPORTED || outcome == Outcome.TOO_SMALL
            val mean = if (measured == 0) null else total / measured
            return Finding(hypothesis, outcome, measured, failed, mean, if (sure) atLeast(needed) else null,
                supports.capital, opposes.capital)
        }

        /** The largest gain on a ladder of one-percent steps that all lower steps have already been beaten up to. */
        private fun atLeast(needed: Double): Double = ladder.takeWhile { it.capital >= needed }.size.minus(1)
            .coerceAtLeast(0).toDouble() / STEPS
    }

    private companion object {
        const val NO_GAIN = 0.5
        const val STEPS = 100
        const val GIVE_UP_AFTER = 5

        /** A gain from -1 to 1 on the scale 0 to 1. */
        fun scaled(gain: Double) = (gain + 1) / 2
    }
}
