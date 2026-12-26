package org.ecangi.agent.iaaa.improve

import org.junit.Assert.*
import org.junit.Test

class ImprovementEngineTest {
    private val baseline = StrategySettings(1, 1, 90)
    private val training = (0 until 16).map {
        SandboxTask("train-$it", "training", 1 + it % 4, 1 + it / 4, 8, 95)
    }
    private val holdout = (0 until 20).map {
        SandboxTask("held-$it", "logic", 2, 1 + it % 2, 4 + it / 2 % 5, 80 + it / 10 * 5)
    }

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
        val report = ImprovementEngine.run(journal, training, holdout, 41L, setOf("logic"), "dot", { 1L }) { false }
        assertNotNull(report.search)
        assertEquals(128, report.search!!.random.evaluations + report.search!!.halving.evaluations)
        val restored = ImprovementHistory.restore(journal.value.records, journal.value.anchor)!!
        assertEquals(baseline, restored.active())
        assertEquals(ImprovementHistory.Kind.RESERVED, journal.value.records[1].kind)
        val again = ImprovementEngine.run(journal, training, holdout.reversed(), 41L, setOf("logic"), "dot", { 2L }) { false }
        assertEquals(ImprovementEngine.State.REFUSED, again.state)
        assertNull(again.search)
    }

    @Test fun failedCasAndCorruptHistoryFailClosedBeforeSearch() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        journal.refuse = true
        assertNull(ImprovementEngine.run(journal, training, holdout, 41L, setOf("logic"), "dot", { 1L }) { false }.search)
        journal.refuse = false
        journal.value = HistoryJournal.Snapshot(emptyList(), journal.value.anchor)
        assertEquals(ImprovementEngine.State.REFUSED,
            ImprovementEngine.run(journal, training, holdout, 41L, setOf("logic"), "dot", { 1L }) { false }.state)
    }

    @Test fun stopAfterReservationNeverPublishesProposal() {
        val journal = MemoryJournal(ImprovementHistory.initialize(baseline))
        val result = ImprovementEngine.run(journal, training, holdout, 41L, setOf("logic"), "dot", { 1L }) {
            journal.value.records.size > 1
        }
        assertEquals(ImprovementEngine.State.STOPPED, result.state)
        assertTrue(journal.value.records.none { it.kind == ImprovementHistory.Kind.PROPOSED })
        assertEquals(baseline, ImprovementHistory.restore(journal.value.records, journal.value.anchor)!!.active())
    }
}
