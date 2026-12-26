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

    @Test fun taskDoesNotHaveExecutableCandidateCode() {
        val task = SandboxTask("t", "logic", 2, 2, 5, 90)
        assertFalse(task.evaluate(StrategySettings(1, 2, 90)))
        assertTrue(task.evaluate(StrategySettings(2, 2, 90)))
        assertFalse(task.evaluate(StrategySettings(4, 4, 90)))
    }
}
