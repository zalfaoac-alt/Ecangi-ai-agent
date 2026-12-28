package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImprovementEngineTest {
    private val baseline = StrategySettings(1, 1, 90)
    private val training = (0 until 16).map {
        SandboxTask("train-$it", "training", 1 + it % 4, 1 + it / 4, 8, 95)
    }
    private val holdout = (0 until 20).map {
        SandboxTask("held-$it", "logic", 2, 1 + it % 2, 4 + it / 2 % 5, 80 + it / 10 * 5)
    }

    private val weakness = WeaknessTarget(
        WeaknessFinder.Weakness(WeaknessFinder.Source.EXPERIENCE, "fixture", 4, 10, false),
        StrategyKnob.entries.toSet()
    )
    private fun request(held: List<SandboxTask> = holdout) =
        ImprovementRun(training, held, fixturePlan(41L), setOf("logic"), weakness, "dot")

    private class MemoryJournal(initial: ImprovementHistory) : HistoryJournal {
        var value = HistoryJournal.Snapshot(initial.records, initial.anchor)
        var refuse = false
        override fun read() = value
        override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean {
            if (refuse || value.anchor != expected || next.records.dropLast(1) != value.records) return false
            value = HistoryJournal.Snapshot(next.records, next.anchor)
            return true
        }
    }

    @Test fun persistsReservationBeforeSearchAndNeverSelfAccepts() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        val report = ImprovementEngine.run(journal, request(), fixtureEvaluator, { 1L }) { false }
        assertNotNull(report.search)
        assertEquals(128, report.search!!.random.evaluations + report.search!!.halving.evaluations)
        val restored = ImprovementHistory.restore(journal.value.records, journal.value.anchor)!!
        assertEquals(baseline, restored.active())
        assertEquals(ImprovementHistory.Kind.RESERVED, journal.value.records[1].kind)
        assertEquals(64, journal.value.records[1].target.length)
        assertEquals(64, journal.value.records.last().evidence.length)
        val again = ImprovementEngine.run(journal, request(holdout.reversed()), fixtureEvaluator, { 2L }) { false }
        assertEquals(ImprovementEngine.State.REFUSED, again.state)
        assertNull(again.search)
    }

    @Test fun failedCasAndCorruptHistoryFailClosedBeforeSearch() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        journal.refuse = true
        assertNull(ImprovementEngine.run(journal, request(), fixtureEvaluator, { 1L }) { false }.search)
        journal.refuse = false
        journal.value = HistoryJournal.Snapshot(emptyList(), journal.value.anchor)
        assertEquals(ImprovementEngine.State.REFUSED,
            ImprovementEngine.run(journal, request(), fixtureEvaluator, { 1L }) { false }.state)
    }

    @Test fun stopAfterReservationNeverPublishesProposal() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        val result = ImprovementEngine.run(journal, request(), fixtureEvaluator, { 1L }) {
            journal.value.records.size > 1
        }
        assertEquals(ImprovementEngine.State.STOPPED, result.state)
        assertTrue(journal.value.records.none { it.kind == ImprovementHistory.Kind.PROPOSED })
        assertEquals(baseline, ImprovementHistory.restore(journal.value.records, journal.value.anchor)!!.active())
    }

    @Test fun searchUsesOnlyKnobsDeclaredRelevantToNamedWeakness() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        val target = WeaknessTarget(weakness.weakness, setOf(StrategyKnob.PATHS))
        val plan = SearchPlan(16, 4, 6, listOf(4, 4), 41L, CostLimits(10, 640, 20_000, 0))
        val run = request().copy(plan = plan, weakness = target)
        val observed = mutableListOf<StrategySettings>()
        val evaluator = StrategyEvaluator { s, t, seed ->
            observed += s
            fixtureEvaluator.evaluate(s, t, seed)
        }
        val result = ImprovementEngine.run(journal, run, evaluator, { 1L }) { false }
        assertNotNull(result.search)
        assertTrue(observed.isNotEmpty())
        assertTrue(observed.all { it.retrievalDepth == baseline.retrievalDepth
            && it.reviewThreshold == baseline.reviewThreshold })
    }

    @Test fun criticalWeaknessCannotAuthorizeSearch() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        val target = WeaknessTarget(weakness.weakness.copy(critical = true), StrategyKnob.entries.toSet())
        val report = ImprovementEngine.run(journal, request().copy(weakness = target), fixtureEvaluator,
            { 1L }) { false }
        assertEquals(ImprovementEngine.State.REFUSED, report.state)
        assertEquals(1, journal.value.records.size)
    }
}
