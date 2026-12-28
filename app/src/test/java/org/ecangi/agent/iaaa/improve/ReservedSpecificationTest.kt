package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReservedSpecificationTest {
    private val base = StrategySettings(1, 1, 90)
    private val weakness = WeaknessTarget(
        WeaknessFinder.Weakness(WeaknessFinder.Source.EXPERIENCE, "fixture", 4, 10, false),
        StrategyKnob.entries.toSet())
    private data class Task(override val id: String, override val category: String,
                            var content: String) : EvaluationTask {
        override fun fingerprint() = content
    }
    private fun tasks(prefix: String, count: Int, category: String) =
        List(count) { Task("$prefix-$it", category, "$prefix-content-$it") }
    private fun request(train: List<EvaluationTask>, held: List<EvaluationTask>) = ImprovementRun(
        train, held, SearchPlan(4, 2, 2, listOf(2), 31L, CostLimits(100, 5000, 10000, 1000)),
        setOf("logic"), weakness, "fixture")
    private class Journal(history: ImprovementHistory, val afterReservation: () -> Unit = {}) : HistoryJournal {
        var snapshot = HistoryJournal.Snapshot(history.records, history.anchor)
        override fun read() = snapshot
        override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean {
            if (expected != snapshot.anchor) return false
            snapshot = HistoryJournal.Snapshot(next.records, next.anchor)
            if (next.records.last().kind == ImprovementHistory.Kind.RESERVED) afterReservation()
            return true
        }
    }

    @Test fun changingEitherManifestAfterReservationRefusesBeforeAnyEvaluatorCall() {
        for (which in listOf("training", "holdout")) {
            val training = tasks("train", 4, "train")
            val held = tasks("hold", 20, "logic")
            val journal = Journal(ImprovementHistory.initialize(base)) {
                (if (which == "training") training else held).first().content = "unreserved"
            }
            var calls = 0
            val report = ImprovementEngine.run(journal, request(training, held),
                StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }, { 1L }) { false }
            assertEquals(which, ImprovementEngine.State.REFUSED, report.state)
            assertEquals(0, calls)
            assertFalse(journal.snapshot.records.any { it.kind == ImprovementHistory.Kind.PROPOSED })
        }
    }

    @Test fun changingAReservedTaskDuringMeasurementRefusesWithoutProposal() {
        val training = tasks("train", 4, "train")
        val held = tasks("hold", 20, "logic")
        val journal = Journal(ImprovementHistory.initialize(base))
        var changed = false
        val report = ImprovementEngine.run(journal, request(training, held),
            StrategyEvaluator { settings, task, _ ->
                if (task.category == "logic" && !changed) {
                    (task as Task).content = "changed-during-measurement"
                    changed = true
                }
                Evaluation(settings.paths >= 2, 1)
            }, { 1L }) { false }
        assertEquals(true, changed)
        assertEquals(ImprovementEngine.State.REFUSED, report.state)
        assertFalse(journal.snapshot.records.any { it.kind == ImprovementHistory.Kind.PROPOSED })
    }
}
