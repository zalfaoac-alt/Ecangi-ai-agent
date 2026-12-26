package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingPlanTest {
    @Test fun `effort grows with the stakes and a question of fact is not put to a vote`() {
        val paths = Stakes.entries.map { ThinkingPlan.effort(TaskProfile(TaskKind.LOGIC, it)).maxPaths }
        assertEquals(paths.sorted().distinct(), paths)
        assertEquals(1, ThinkingPlan.effort(TaskProfile(TaskKind.FACT, Stakes.HIGH)).maxPaths)
    }

    @Test fun `every kind of question has every strategy once`() {
        TaskKind.entries.forEach { assertEquals(Strategy.entries.toSet(), ThinkingPlan.firstOrder(it).toSet()) }
        TaskKind.entries.forEach { assertEquals(Strategy.entries.size, ThinkingPlan.firstOrder(it).size) }
    }

    @Test fun `without experience the first order is kept`() {
        TaskKind.entries.forEach { assertEquals(ThinkingPlan.firstOrder(it), StrategyBook().order(it)) }
    }

    @Test fun `a strategy that keeps failing goes last, for that kind of question only`() {
        val book = StrategyBook()
        repeat(12) { book.record(TaskKind.LOGIC, Strategy.FORMAL, false) }
        assertEquals(Strategy.FORMAL, book.order(TaskKind.LOGIC).last())
        assertEquals(Strategy.FORMAL, book.order(TaskKind.CALCULATION).first())
    }

    @Test fun `one unlucky result does not bury a strategy below a proven bad one`() {
        val book = StrategyBook(mapOf((TaskKind.LOGIC to Strategy.DIRECT) to Tally(2, 20)))
        book.record(TaskKind.LOGIC, Strategy.FORMAL, false)
        val order = book.order(TaskKind.LOGIC)
        assertTrue(order.indexOf(Strategy.FORMAL) < order.indexOf(Strategy.DIRECT))
        assertEquals(Tally(0, 1), book.snapshot()[TaskKind.LOGIC to Strategy.FORMAL])
    }
}
