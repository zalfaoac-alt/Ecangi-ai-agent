package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GptIndependentImprovementHeldOutTest {
    private val baseline = StrategySettings(1, 1, 90)
    private val candidate = StrategySettings(2, 1, 90)

    private data class Fixture(
        override val id: String, val definition: String, override val category: String = "protected"
    ) : EvaluationTask {
        override fun fingerprint(): String = definition
    }

    private class Ledger(initial: ImprovementHistory) : HistoryJournal {
        var state = initial
            private set

        override fun read() = HistoryJournal.Snapshot(state.records, state.anchor)

        override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean {
            if (expected != state.anchor || next.records.dropLast(1) != state.records) return false
            state = next
            return true
        }
    }

    private fun fixtures(prefix: String, count: Int) =
        List(count) { Fixture("$prefix-id-$it", "$prefix-definition-$it") }

    private fun runRequest(train: List<EvaluationTask>, held: List<EvaluationTask>) = ImprovementRun(
        train, held, SearchPlan(2, 2, 1, listOf(1), 17, CostLimits(10, 100, 100, 0)),
        setOf("protected"), WeaknessTarget(WeaknessFinder.Weakness(
            WeaknessFinder.Source.EXPERIENCE, "synthetic-route", 2, 5, false
        ), setOf(StrategyKnob.PATHS)), "experiment_author"
    )

    private fun gateRequest(held: List<EvaluationTask>, count: Int = 2) = PairedGate.Request(
        baseline, candidate, emptyList(), OneUseHoldout(held), HoldoutPlan(count, 19, 10, 100, 0),
        setOf("protected")
    )

    @Test
    fun priorTrainingCannotBecomeAnIndependentHoldoutInTheNextRound() {
        val ledger = Ledger(ImprovementHistory.initialize(baseline))
        val train = fixtures("first-train", 2)
        val first = ImprovementEngine.run(ledger, runRequest(train, fixtures("first-held", 2)),
            StrategyEvaluator { _, _, _ -> Evaluation(true, 1) }, { 1L }, { false })
        assertEquals(ImprovementEngine.State.REJECTED, first.state)
        val earlierTraining = train.map { it.copy(id = "relabeled-${it.id}") }
        var calls = 0
        val second = ImprovementEngine.run(ledger, runRequest(fixtures("new-train", 2), earlierTraining),
            StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }, { 2L }, { false })
        assertEquals("Holdout must be unseen by prior search", ImprovementEngine.State.REFUSED, second.state)
        assertEquals(0, calls)
    }

    @Test
    fun previouslyConsumedHoldoutCannotBeReusedUnderOtherIdentifiers() {
        val ledger = Ledger(ImprovementHistory.initialize(baseline))
        val held = fixtures("held", 2)
        val evaluator = StrategyEvaluator { _, _, _ -> Evaluation(true, 1) }
        assertEquals(ImprovementEngine.State.REJECTED,
            ImprovementEngine.run(ledger, runRequest(fixtures("train", 2), held), evaluator,
                { 1L }, { false }).state)
        val oldAnchor = ledger.state.anchor
        var calls = 0
        val second = ImprovementEngine.run(ledger,
            runRequest(fixtures("other-train", 2), held.map { it.copy(id = "new-${it.id}") }),
            StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }, { 2L }, { false })
        assertEquals(ImprovementEngine.State.REFUSED, second.state)
        assertEquals(0, calls)
        assertEquals(oldAnchor, ledger.state.anchor)
    }

    @Test
    fun sixDiscordantWinsClearTwoCandidateAdjustment() {
        val report = PairedGate.evaluate(gateRequest(fixtures("six", 6)),
            StrategyEvaluator { settings, _, _ -> Evaluation(settings == candidate, 1) }, { false })
        assertEquals(GateVerdict.PROPOSED, report.verdict)
        assertEquals(6, report.sample)
        assertEquals(0.03125, requireNotNull(report.adjustedP), 1e-12)
    }

    @Test
    fun fiveDiscordantWinsDoNotClearTwoCandidateAdjustment() {
        val report = PairedGate.evaluate(gateRequest(fixtures("five", 5)),
            StrategyEvaluator { settings, _, _ -> Evaluation(settings == candidate, 1) }, { false })
        assertEquals(GateVerdict.REJECTED, report.verdict)
        assertEquals(0.0625, requireNotNull(report.adjustedP), 1e-12)
    }

    @Test
    fun protectedFailureVetoesLargeAverageGain() {
        val tasks = fixtures("wins", 15) + Fixture("loss", "loss", "protected")
        val report = PairedGate.evaluate(gateRequest(tasks),
            StrategyEvaluator { settings, task, _ ->
                Evaluation(if (task.id == "loss") settings == baseline else settings == candidate, 1)
            }, { false })
        assertTrue(requireNotNull(report.adjustedP) < 0.05)
        assertEquals(setOf("protected"), report.regressed)
        assertEquals(GateVerdict.REJECTED, report.verdict)
    }

    @Test
    fun pairedSeedsAreStableAcrossRelabelAndOrderButVaryByDefinition() {
        val tasks = fixtures("seed", 8)
        fun recorded(cases: List<EvaluationTask>): Map<String, Set<Long>> {
            val seeds = mutableMapOf<String, MutableSet<Long>>()
            PairedGate.evaluate(gateRequest(cases), StrategyEvaluator { _, task, seed ->
                seeds.getOrPut(task.fingerprint()) { mutableSetOf() }.add(seed)
                Evaluation(true, 1)
            }, { false })
            return seeds
        }
        val first = recorded(tasks)
        val second = recorded(tasks.reversed().map { it.copy(id = "changed-${it.id}") })
        assertEquals(first, second)
        assertTrue(first.values.all { it.size == 1 })
        assertEquals(8, first.values.flatten().toSet().size)
    }

    @Test
    fun stopDuringLastHeldoutCallDiscardsVoteAndConsumesHoldout() {
        val request = gateRequest(fixtures("stop", 6))
        var stopped = false
        var calls = 0
        val evaluator = StrategyEvaluator { settings, _, _ ->
            calls++
            if (calls == 12) stopped = true
            Evaluation(settings == candidate, 1)
        }
        val report = PairedGate.evaluate(request, evaluator) { stopped }
        assertEquals(GateVerdict.STOPPED, report.verdict)
        assertEquals(12, calls)
        stopped = false
        assertEquals(GateVerdict.REFUSED, PairedGate.evaluate(request, evaluator) { stopped }.verdict)
        assertEquals(12, calls)
    }

    @Test
    fun costOverrunRefusesAndStartsNoMoreCalls() {
        var calls = 0
        val report = PairedGate.evaluate(gateRequest(fixtures("cost", 6)),
            StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, Long.MAX_VALUE) }, { false })
        assertEquals(GateVerdict.REFUSED, report.verdict)
        assertEquals(1, calls)
        assertEquals(Long.MAX_VALUE, report.costs.single().cost)
    }

    @Test
    fun interruptedSearchPreservesAcceptedSettingsAndDoesNotPropose() {
        val ledger = Ledger(ImprovementHistory.initialize(baseline))
        var stopped = false
        var calls = 0
        val report = ImprovementEngine.run(ledger,
            runRequest(fixtures("training", 2), fixtures("heldout", 6)),
            StrategyEvaluator { _, _, _ -> calls++; stopped = true; Evaluation(true, 1) },
            { 1L }, { stopped })
        assertEquals(ImprovementEngine.State.STOPPED, report.state)
        assertEquals(1, calls)
        assertEquals(baseline, ledger.state.active())
        assertEquals(ImprovementHistory.Kind.RESERVED, ledger.state.records.last().kind)
    }

    @Test
    fun selfApprovalIsForbiddenAndDeclineProofCannotAccept() {
        val start = ImprovementHistory.initialize(baseline)
        val reserved = requireNotNull(start.reserve(ImprovementHistory.digest("held"), 1))
        val proposed = requireNotNull(reserved.propose(candidate,
            ImprovementHistory.digest("report"), "author", 2))
        val authorizing = HistoryApproval { _, _, _ -> true }
        assertNull(proposed.accept("author", "proof", authorizing, 3))
        val declineOnly = HistoryApproval { _, digest, proof ->
            digest == proposed.declineDigest() && proof == "decline-proof"
        }
        assertNull(proposed.accept("auditor", "decline-proof", declineOnly, 3))
        val declined = requireNotNull(proposed.decline("auditor", "decline-proof", declineOnly, 3))
        assertEquals(baseline, declined.active())
        assertNull(declined.accept("auditor", "decline-proof", declineOnly, 4))
    }

    @Test
    fun modifiedOrShortenedHistoryCannotRestoreAgainstAuthenticatedAnchor() {
        val initial = ImprovementHistory.initialize(baseline)
        val reserved = requireNotNull(initial.reserve(ImprovementHistory.digest("held"), 1))
        val proposed = requireNotNull(reserved.propose(candidate,
            ImprovementHistory.digest("report"), "author", 2))
        val changed = proposed.records.toMutableList()
        changed[1] = changed[1].copy(timestamp = 0)
        assertNull(ImprovementHistory.restore(changed, proposed.anchor))
        assertNull(ImprovementHistory.restore(reserved.records, proposed.anchor))
        assertNotNull(ImprovementHistory.restore(proposed.records, proposed.anchor))
    }

    @Test
    fun unknownSecuritySettingIsRefusedAndWeaknessChangesOnlyEligibleKnob() {
        assertNull(StrategySettings.parse(baseline.fields() + ("stopEnabled" to 0)))
        val weakness = WeaknessFinder.Weakness(WeaknessFinder.Source.FAILURE_LOG, "route", 3, null, false)
        val target = WeaknessTarget(weakness, setOf(StrategyKnob.PATHS))
        val domain = target.domain(baseline)
        assertEquals(4, domain.size)
        assertTrue(domain.all { it.retrievalDepth == baseline.retrievalDepth &&
            it.reviewThreshold == baseline.reviewThreshold })
        assertFalse(WeaknessTarget(weakness.copy(critical = true), setOf(StrategyKnob.PATHS)).valid())
    }
}
