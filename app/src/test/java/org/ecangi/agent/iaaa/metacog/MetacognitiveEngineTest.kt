package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MetacognitiveEngineTest {
    private val logic = TaskProfile(TaskKind.LOGIC)
    private var calls = 0

    /** Answers in turn; each from its own family unless [family] is given. */
    private fun replies(vararg answers: String?, family: String? = null) = PathRunner { _, _ ->
        answers[calls++ % answers.size]?.let { PathAnswer(it, family ?: "m$calls") }
    }
    private fun solve(runner: PathRunner, task: TaskProfile = logic, checker: AnswerChecker = AnswerChecker { null },
                      book: StrategyBook = StrategyBook(), effort: Effort = ThinkingPlan.effort(task)) = runBlocking {
        MetacognitiveEngine(runner, checker, book).solve(task, effort)
    }

    @Test fun `agreement of separate families stops early and is called agreement`() {
        val f = solve(replies("7"))
        assertEquals(Verdict.AGREED, f.verdict)
        assertEquals("7", f.answer)
        assertEquals(3, calls)
        assertEquals(0.9375, f.confidence!!, 1e-9)
    }

    @Test fun `the same agreement inside one model needs more and may stay unproven`() {
        val f = solve(replies("7", family = "one"))
        assertEquals(5, calls)
        assertEquals(Verdict.NEEDS_EVIDENCE, f.verdict)
        assertNull(f.confidence)
    }

    @Test fun `a decisive check beats any majority`() {
        val f = solve(replies("8", "8", "7"), checker = { Check(it == "7", true, "recalculated") })
        assertEquals(Verdict.VERIFIED, f.verdict)
        assertEquals("7", f.answer)
        assertEquals("recalculated", f.evidence)
    }

    @Test fun `a refuted answer never comes back, however often it is repeated`() {
        val f = solve(replies("8"), checker = { Check(false, true, "wrong") })
        assertEquals(Verdict.NO_ANSWER, f.verdict)
        assertNull(f.answer)
        assertEquals(5, calls)
    }

    @Test fun `each distinct answer is checked once`() {
        var checks = 0
        solve(replies("1", "2"), checker = { checks++; null })
        assertEquals(2, checks)
    }

    @Test fun `a passed check that does not decide is not a proof`() {
        val f = solve(replies("7"), checker = { Check(true, false, "plausible") })
        assertEquals(Verdict.AGREED, f.verdict)
    }

    @Test fun `a failed check that does not decide keeps the answer from being trusted`() {
        val f = solve(replies("7"), checker = { Check(false, false, "looks odd") })
        assertEquals(Verdict.NEEDS_EVIDENCE, f.verdict)
    }

    @Test fun `an even split is disputed and shows both`() {
        val f = solve(replies("1", "2"), effort = Effort(4, 0.9))
        assertEquals(Verdict.DISPUTED, f.verdict)
        assertEquals(0.5, f.confidence!!, 0.0)
        assertEquals(listOf("2"), f.alternatives)
    }

    @Test fun `a question of fact is asked once and sent for evidence`() {
        val f = solve(replies("1912"), TaskProfile(TaskKind.FACT, Stakes.HIGH))
        assertEquals(1, calls)
        assertEquals(Verdict.NEEDS_EVIDENCE, f.verdict)
    }

    @Test fun `failures are missing answers and the run goes on`() {
        var n = 0
        val f = solve(PathRunner { _, _ -> if (n++ == 0) error("network") else PathAnswer("7", "m$n") })
        assertEquals(Verdict.AGREED, f.verdict)
        assertEquals(4, f.paths.size)
        assertNull(f.paths.first().key)
        assertEquals(Verdict.NO_ANSWER, solve(PathRunner { _, _ -> null }).verdict)
    }

    @Test fun `a path that hangs is given up`() = runBlocking {
        val engine = MetacognitiveEngine({ _, _ -> awaitCancellation() }, pathTimeoutMs = 5)
        assertEquals(Verdict.NO_ANSWER, engine.solve(logic, Effort(2, 0.9)).verdict)
    }

    @Test fun `cancelling is never swallowed`() {
        assertThrows(CancellationException::class.java) {
            solve(PathRunner { _, _ -> throw CancellationException("stop") })
        }
    }

    @Test fun `stop makes no further call and does not claim agreement`() = runBlocking {
        val engine = MetacognitiveEngine(replies("7"), stopped = { calls >= 2 })
        val f = engine.solve(logic)
        assertEquals(2, calls)
        assertEquals(Verdict.STOPPED, f.verdict)
    }

    @Test fun `assumptions of all paths to the answer are shown`() {
        var n = 0
        val f = solve(PathRunner { _, _ -> n++; PathAnswer("7", "m$n", listOf("a$n")) })
        assertEquals(listOf("a1", "a2", "a3"), f.assumptions)
    }

    @Test fun `only decisive checks teach which strategy works`() {
        val book = StrategyBook()
        solve(replies("7"), book = book)
        assertTrue(book.snapshot().isEmpty())
        solve(replies("7"), checker = { Check(true, true, "ok") }, book = book)
        assertNotNull(book.snapshot()[TaskKind.LOGIC to Strategy.FORMAL])
    }

    @Test fun `a check that ends after stop proves and teaches nothing`() = runBlocking {
        var stop = false
        val book = StrategyBook()
        val checker = AnswerChecker { stop = true; Check(true, true, "late") }
        val f = MetacognitiveEngine(replies("7"), checker, book, stopped = { stop }).solve(logic)
        assertEquals(Verdict.STOPPED, f.verdict)
        assertNull(f.evidence)
        assertTrue(book.snapshot().isEmpty())
    }

    @Test fun `stop at the final publication boundary cannot return an earlier verified answer`() = runBlocking {
        var checked = false
        var afterCheck = 0
        val checker = AnswerChecker { checked = true; Check(true, true, "completed before stop") }
        val engine = MetacognitiveEngine(replies("7"), checker,
            stopped = { checked && ++afterCheck >= 2 })
        val f = engine.solve(logic, Effort(1, 0.9))
        assertEquals(Verdict.STOPPED, f.verdict)
        assertNull(f.answer)
        assertNull(f.evidence)
    }

    @Test fun `an answer that arrives after stop is left out`() = runBlocking {
        var stop = false
        val engine = MetacognitiveEngine({ _, _ -> stop = true; PathAnswer("7", "m") }, stopped = { stop })
        val f = engine.solve(logic)
        assertEquals(Verdict.STOPPED, f.verdict)
        assertNull(f.answer)
    }

    @Test fun `an opposite answer survives when the first one is refuted`() {
        val f = solve(replies("2 > 3", "2 < 3"), checker = { Check(it == "2 < 3", true, "compared") })
        assertEquals("2 < 3", f.answer)
        assertEquals(Verdict.VERIFIED, f.verdict)
    }
}
