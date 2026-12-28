package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoleManifestTest {
    @get:Rule val directory = TemporaryFolder()
    private val base = StrategySettings(1, 1, 90)
    private data class Task(override val id: String, val content: String) : EvaluationTask {
        override val category = "protected"
        override fun fingerprint() = content
    }

    private class Anchor : HistoryAnchorAuthority {
        var value: ImprovementHistory.Anchor? = null
        override fun read() = value
        override fun seal(expected: ImprovementHistory.Anchor?, next: ImprovementHistory.Anchor): Boolean {
            if (expected != value) return false
            value = next
            return true
        }
    }

    private fun tasks(name: String) = List(2) { Task("$name-$it", "$name-content-$it") }
    private fun request(train: List<Task>, held: List<Task>) = ImprovementRun(
        train, held, SearchPlan(2, 2, 1, listOf(1), 17, CostLimits(10, 100, 100, 0)),
        setOf("protected"), WeaknessTarget(WeaknessFinder.Weakness(
            WeaknessFinder.Source.EXPERIENCE, "route", 2, 5, false
        ), setOf(StrategyKnob.PATHS)), "author"
    )
    private fun relabel(tasks: List<Task>) = tasks.reversed().map { it.copy(id = "new-${it.id}") }
    private val evaluator = StrategyEvaluator { _, _, _ -> Evaluation(true, 1) }

    @Test fun threeRoundsPermitTrainingReuseButNeverPromoteSeenCasesToHoldout() {
        val root = directory.newFolder()
        val anchor = Anchor()
        val journal = AnchoredFileJournal(root, anchor)
        assertTrue(journal.initialize(ImprovementHistory.initialize(base)))
        val train = tasks("first-train")
        val held = tasks("first-held")
        assertEquals(ImprovementEngine.State.REJECTED,
            ImprovementEngine.run(journal, request(train, held), evaluator, { 1L }) { false }.state)
        val reopened = AnchoredFileJournal(root, anchor)
        val nextHeld = tasks("second-held")
        // One old training case and one consumed holdout may both become training.
        val secondTrain = listOf(train.first(), held.first())
        assertEquals(ImprovementEngine.State.REJECTED,
            ImprovementEngine.run(reopened, request(secondTrain, nextHeld), evaluator, { 2L }) { false }.state)
        val previous = reopened.read()!!
        for (used in listOf(train, held, nextHeld)) {
            var calls = 0
            val report = ImprovementEngine.run(reopened, request(tasks("fresh"), relabel(used)),
                StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }, { 3L }) { false }
            assertEquals(ImprovementEngine.State.REFUSED, report.state)
            assertEquals(0, calls)
            assertEquals(previous, reopened.read())
        }
        assertEquals(ImprovementEngine.State.REJECTED,
            ImprovementEngine.run(reopened, request(nextHeld, tasks("third-held")), evaluator, { 3L }) { false }.state)
        assertEquals(7, reopened.read()!!.records.size)
    }

    @Test fun stopAfterReservationConsumesBothRolesBeforeFirstEvaluatorCall() {
        val journal = AnchoredFileJournal(directory.newFolder(), Anchor())
        assertTrue(journal.initialize(ImprovementHistory.initialize(base)))
        val train = tasks("train")
        val held = tasks("held")
        var calls = 0
        val counted = StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }
        val report = ImprovementEngine.run(journal, request(train, held), counted, { 1L }) {
            requireNotNull(journal.read()).records.size > 1
        }
        assertEquals(ImprovementEngine.State.STOPPED, report.state)
        val reserved = journal.read()!!
        assertEquals(0, calls)
        assertEquals(2, reserved.records.size)
        for (used in listOf(train, held)) {
            assertEquals(ImprovementEngine.State.REFUSED,
                ImprovementEngine.run(journal, request(tasks("fresh"), relabel(used)), counted, { 2L }) { false }.state)
            assertEquals(reserved, journal.read())
        }
        assertEquals(0, calls)
        assertEquals(ImprovementEngine.State.REJECTED,
            ImprovementEngine.run(journal, request(held, tasks("fresh-held")), evaluator, { 2L }) { false }.state)
    }

    @Test fun oldAuthenticatedHistoryRemainsReadableButNewRunsFailClosed() {
        val initial = ImprovementHistory.initialize(base)
        val held = "a".repeat(64)
        val hash = ImprovementHistory.digest("P16-HISTORY-V1", "RESERVED", initial.anchor.head,
            "1", "", held, "", "")
        val legacy = ImprovementHistory.Entry(ImprovementHistory.Kind.RESERVED, initial.anchor.head,
            1, null, held, "", "", hash)
        val anchor = ImprovementHistory.Anchor(2, hash)
        val restored = ImprovementHistory.restore(initial.records + legacy, anchor)!!
        assertTrue(restored.hasLegacyReservations)
        assertNull(restored.reserve("b".repeat(64), 2))
        val journal = AnchoredFileJournal(directory.newFolder(), Anchor())
        assertTrue(journal.initialize(initial))
        assertTrue(journal.append(initial.anchor, restored))
        val before = journal.read()!!
        var calls = 0
        val result = ImprovementEngine.run(journal, request(tasks("train"), tasks("held")),
            StrategyEvaluator { _, _, _ -> calls++; Evaluation(true, 1) }, { 2L }) { false }
        assertEquals(ImprovementEngine.State.REFUSED, result.state)
        assertNotNull(result.reason)
        assertEquals(0, calls)
        assertEquals(before, journal.read())
        assertFalse(journal.initialize(initial))
    }

    @Test fun trainingManifestIsAuthenticatedAndReplayRejectsOverlappingRoles() {
        val initial = ImprovementHistory.initialize(base)
        val held = "a".repeat(64)
        val train = "b".repeat(64)
        val current = initial.reserveTasks(setOf(held), 1, trainingDigests = setOf(train))!!
        val row = current.records.last()
        assertEquals(train, row.trainingManifest)
        assertEquals(held, row.evidence)
        val tampered = row.copy(trainingManifest = "c".repeat(64))
        assertNull(ImprovementHistory.restore(initial.records + tampered, current.anchor))
        assertNull(ImprovementHistory.restore(initial.records + row.copy(trainingManifest = null), current.anchor))
        val badHash = ImprovementHistory.digest("P16-HISTORY-V2", "RESERVED", initial.anchor.head,
            "1", "", held, "", "", held)
        val overlapping = row.copy(trainingManifest = held, hash = badHash)
        assertNull(ImprovementHistory.restore(initial.records + overlapping, ImprovementHistory.Anchor(2, badHash)))
        assertNull(current.reserveTasks(setOf(train), 2))
    }
}
