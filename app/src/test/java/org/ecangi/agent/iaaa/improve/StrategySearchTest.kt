package org.ecangi.agent.iaaa.improve

import org.junit.Assert.*
import org.junit.Test

class StrategySearchTest {
    private fun tasks(n: Int, prefix: String) = (0 until n).map {
        SandboxTask("$prefix-$it", if (it % 2 == 0) "logic" else "evidence",
            1 + it % 3, 1 + it % 2, 7, 85)
    }

    @Test fun equalBudgetsAndRepeatableSearch() {
        val training = tasks(16, "train")
        val first = StrategySearch.compare(training, 64, 41L) { false }
        val second = StrategySearch.compare(training, 64, 41L) { false }
        assertEquals(first, second)
        assertEquals(64, first.random.evaluations)
        assertEquals(64, first.halving.evaluations)
        assertNotNull(first.chosen)
    }

    @Test fun stopPreventsProposalAndBoundsWork() {
        var calls = 0
        val result = StrategySearch.compare(tasks(16, "train"), 64, 41L) { ++calls > 9 }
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
        val result = StrategySearch.compare(training, 64, 41L) { false }
        assertEquals(6, result.random.comparisonPasses)
        assertEquals(8, result.halving.comparisonPasses)
        val outcome = PairedGate.evaluate(StrategySettings(1, 1, 90), requireNotNull(result.chosen),
            training, OneUseHoldout(held), 8, setOf("easy", "challenge")) { false }
        assertEquals(10, outcome.baselinePassed)
        assertEquals(8, outcome.candidatePassed)
        assertEquals(setOf("easy"), outcome.regressed)
        assertEquals(GateVerdict.REJECTED, outcome.verdict)
    }

    @Test fun taskDoesNotHaveExecutableCandidateCode() {
        val task = SandboxTask("t", "logic", 2, 2, 5, 90)
        assertFalse(task.evaluate(StrategySettings(1, 2, 90)))
        assertTrue(task.evaluate(StrategySettings(2, 2, 90)))
        assertFalse(task.evaluate(StrategySettings(4, 4, 90)))
    }
}
