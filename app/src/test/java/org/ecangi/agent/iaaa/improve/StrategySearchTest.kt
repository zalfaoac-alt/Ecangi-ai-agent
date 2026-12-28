package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assert.assertThrows
import org.junit.Test

internal val fixtureEvaluator = StrategyEvaluator { settings, task, _ ->
    Evaluation((task as SandboxTask).evaluate(settings), 1)
}
internal fun fixturePlan(seed: Long) = SearchPlan(16, 8, 6, listOf(3, 4, 4), seed, CostLimits(10, 640, 20_000, 0))
internal fun fixtureGate(tried: Int) = HoldoutPlan(tried, 41L, 10, 20_000, 0)

class StrategySearchTest {
    private fun tasks(n: Int, prefix: String) = (0 until n).map {
        SandboxTask("$prefix-$it", if (it % 2 == 0) "logic" else "evidence",
            1 + it % 3, 1 + it % 2, 7, 85)
    }

    @Test fun equalBudgetsAndRepeatableSearch() {
        val training = tasks(16, "train")
        val first = StrategySearch.compare(training, fixturePlan(41L), StrategySettings.domain(),
            fixtureEvaluator) { false }
        val second = StrategySearch.compare(training, fixturePlan(41L), StrategySettings.domain(),
            fixtureEvaluator) { false }
        assertEquals(first, second)
        assertEquals(64, first.random.evaluations)
        assertEquals(64, first.halving.evaluations)
        assertNotNull(first.chosen)
    }

    @Test fun stopPreventsProposalAndBoundsWork() {
        var calls = 0
        val result = StrategySearch.compare(tasks(16, "train"), fixturePlan(41L), StrategySettings.domain(),
            fixtureEvaluator) { ++calls > 9 }
        assertNull(result.chosen)
        assertTrue(result.random.evaluations + result.halving.evaluations <= 9)
    }

    @Test fun declaredSyntheticComparisonRejectsProtectedRegression() {
        val training = (0 until 16).map {
            SandboxTask("train-$it", "training", 1 + it % 4, 1 + it / 4, 8, 95)
        }
        val held = (0 until 10).map {
            SandboxTask("simple-$it", "easy", 1, 1, 2 + it % 5, 80 + it / 5 * 5)
        } + (0 until 10).map {
            SandboxTask("complex-$it", "challenge", 3, 2, 4 + it % 5, 90 + it / 5 * 10)
        }
        val result = StrategySearch.compare(training, fixturePlan(41L), StrategySettings.domain(),
            fixtureEvaluator) { false }
        assertEquals(6, result.random.comparisonPasses)
        assertEquals(8, result.halving.comparisonPasses)
        val outcome = PairedGate.evaluate(PairedGate.Request(StrategySettings(1, 1, 90),
            requireNotNull(result.chosen), training, OneUseHoldout(held), fixtureGate(8), setOf("easy",
                "challenge")), fixtureEvaluator) { false }
        assertEquals(10, outcome.baselinePassed)
        assertEquals(8, outcome.candidatePassed)
        assertEquals(setOf("easy"), outcome.regressed)
        assertEquals(GateVerdict.REJECTED, outcome.verdict)
    }

    @Test fun invalidPlanCannotRunAndExcessiveCostIsRecorded() {
        try {
            SearchPlan(16, 8, 6, listOf(3, 4, 3), 41L, CostLimits(10, 640, 20_000, 0))
            fail("unequal allocation")
        } catch (_: IllegalArgumentException) { }
        val evaluator = StrategyEvaluator { _, _, _ -> Evaluation(true, 11) }
        val result = StrategySearch.compare(tasks(16, "train"), fixturePlan(41L), StrategySettings.domain(),
            evaluator) { false }
        assertNull(result.chosen)
        assertEquals(1, result.random.evaluations)
        assertEquals(11L, result.random.costs.single().cost)
    }

    @Test fun taskDoesNotHaveExecutableCandidateCode() {
        val task = SandboxTask("t", "logic", 2, 2, 5, 90)
        assertFalse(task.evaluate(StrategySettings(1, 2, 90)))
        assertTrue(task.evaluate(StrategySettings(2, 2, 90)))
        assertFalse(task.evaluate(StrategySettings(4, 4, 90)))
    }

    @Test fun invalidAllocationOrCostLimitsCannotDefineExperiment() {
        val limits = CostLimits(10, 640, 20_000, 0)
        val invalid = listOf<() -> Any>(
            { SearchPlan(0, 8, 6, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(2001, 8, 6, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 1, 6, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 65, 6, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 3, 6, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 8, 0, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 8, 17, listOf(3, 4, 4), 41L, limits) },
            { SearchPlan(16, 8, 6, listOf(0, 4, 4), 41L, limits) },
            { SearchPlan(16, 8, 6, listOf(3, 4), 41L, limits) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 17), 41L, limits) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(case = 0)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(case = 1_000_001)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(method = 0)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(method = 1_000_000_001)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(holdout = 0)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(holdout = 1_000_000_001)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(increase = -1)) },
            { SearchPlan(16, 8, 6, listOf(3, 4, 4), 41L, limits.copy(increase = 20_001)) }
        )
        invalid.forEach { make -> assertThrows(IllegalArgumentException::class.java) { make() } }
    }

    @Test fun malformedTaskOrCostEvidenceIsRejected() {
        val task = SandboxTask("fixture", "logic", 2, 2, 5, 90)
        val invalid = listOf<() -> Any>(
            { task.copy(id = "") }, { task.copy(id = "a".repeat(81)) },
            { task.copy(category = "") }, { task.copy(category = "b".repeat(81)) },
            { task.copy(requiredPaths = 0) }, { task.copy(requiredPaths = 5) },
            { task.copy(requiredRetrieval = 0) }, { task.copy(requiredRetrieval = 5) },
            { task.copy(maxEffort = 1) }, { task.copy(maxEffort = 9) },
            { task.copy(minReviewThreshold = 79) }, { task.copy(minReviewThreshold = 101) },
            { Evaluation(true, -1) }
        )
        invalid.forEach { make -> assertThrows(IllegalArgumentException::class.java) { make() } }
        assertFalse(task.evaluate(StrategySettings(2, 1, 90)))
        assertFalse(task.evaluate(StrategySettings(2, 2, 85)))
    }

    @Test fun trainingSeedIsStableAcrossArmsAndDistinctAcrossTasks() {
        val training = tasks(16, "train").mapIndexed { i, task ->
            // Every fingerprint used here is distinct.
            task.copy(id = "seed-$i", requiredPaths = 1 + i % 4, requiredRetrieval = 1 + i / 4)
        }
        val received = mutableMapOf<String, MutableSet<Long>>()
        val evaluator = StrategyEvaluator { settings, task, seed ->
            received.getOrPut(task.fingerprint()) { mutableSetOf() }.add(seed)
            fixtureEvaluator.evaluate(settings, task, seed)
        }
        StrategySearch.compare(training, fixturePlan(41L), StrategySettings.domain(), evaluator) { false }
        assertEquals(16, received.size)
        assertTrue(received.values.all { it.size == 1 })
        assertEquals(16, received.values.flatten().distinct().size)
    }

}
