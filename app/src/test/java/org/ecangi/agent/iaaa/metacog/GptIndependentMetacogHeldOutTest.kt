package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent audit cases based on the exposed P15 API; no author test fixtures used. */
class GptIndependentMetacogHeldOutTest {
    @Test fun mathematicalOperatorsDoNotCollapseContraryAnswers() {
        assertNotEquals(AnswerKey.of("2 < 3"), AnswerKey.of("2 > 3"))
        assertNotEquals(AnswerKey.of("8 + 4"), AnswerKey.of("8 - 4"))
    }

    @Test fun decisiveRefutationCannotSuppressADistinctCorrectAnswer() = runBlocking {
        var attempts = 0
        val engine = MetacognitiveEngine(
            PathRunner { _, _ ->
                attempts++
                PathAnswer(if (attempts == 1) "2 > 3" else "2 < 3", "family")
            },
            AnswerChecker { answer -> Check(answer == "2 < 3", true, "integer comparison") }
        )
        val result = engine.solve(TaskProfile(TaskKind.LOGIC), Effort(2, 0.99))
        assertEquals(Verdict.VERIFIED, result.verdict)
        assertEquals("2 < 3", result.answer)
        assertEquals(2, attempts)
    }

    @Test fun stopDuringDecisiveCheckCannotReportVerifiedOrLearn() = runBlocking {
        var stop = false
        val book = StrategyBook()
        val engine = MetacognitiveEngine(
            PathRunner { _, _ -> PathAnswer("7", "family") },
            AnswerChecker {
                stop = true
                Check(true, true, "arithmetic")
            },
            book = book, stopped = { stop }
        )
        val result = engine.solve(TaskProfile(TaskKind.CALCULATION), Effort(3, 0.95))
        assertEquals(Verdict.STOPPED, result.verdict)
        assertTrue("no learning after Stop", book.snapshot().isEmpty())
    }

    @Test fun aFirstStopDoesNotStartAnyOutsideStep() = runBlocking {
        var calls = 0
        val engine = MetacognitiveEngine(
            PathRunner { _, _ -> calls++; PathAnswer("yes", "family") },
            AnswerChecker { calls++; Check(true, true, "unused") },
            stopped = { true }
        )
        assertEquals(Verdict.STOPPED, engine.solve(TaskProfile(TaskKind.LOGIC)).verdict)
        assertEquals(0, calls)
    }

    @Test fun repeatedUnverifiedFactIsNotProof() = runBlocking {
        val engine = MetacognitiveEngine(PathRunner { _, _ -> PathAnswer("claim", "same") })
        val result = engine.solve(TaskProfile(TaskKind.FACT), Effort(8, 0.75))
        assertEquals(Verdict.NEEDS_EVIDENCE, result.verdict)
        assertNull(result.confidence)
    }

    @Test fun contradictoryObservationDefeatsTransitiveConclusion() {
        val ledger = BeliefLedger()
        ledger.observe("a", "valve open", "sensor A")
        ledger.infer("b", "flow possible", setOf("a"))
        ledger.infer("c", "downstream flow possible", setOf("b"))
        ledger.observe("d", "valve closed", "sensor B")
        ledger.contradict(setOf("a", "d"))
        assertEquals(Standing.DISPUTED, ledger.judge("c").standing)
        ledger.withdraw("d")
        assertEquals(Standing.ESTABLISHED, ledger.judge("c").standing)
    }

    @Test fun differentStatementCannotReuseAnExistingConclusionIdentity() {
        val ledger = BeliefLedger()
        ledger.assume("weak", "unverified premise")
        ledger.observe("strong", "verified premise", "independent reading")
        ledger.infer("claim", "valve open", setOf("weak"))
        val rejected = runCatching {
            ledger.infer("claim", "valve closed", setOf("strong"))
        }.isFailure
        assertTrue("a different proposition cannot lend its evidence to the original", rejected)
        assertEquals(Standing.CONDITIONAL, ledger.judge("claim").standing)
    }

    @Test fun conditionalProbabilityOfMutuallyExclusiveValuesIsZero() {
        val table = ObservedTable(listOf("x"), mapOf(listOf(0) to 1.0, listOf(1) to 3.0))
        assertEquals(0.0, table.probability(mapOf("x" to 1), mapOf("x" to 0))!!, 0.0)
    }

    @Test fun missingOverlapInConfounderGroupsIsNotACausalEstimate() {
        val graph = CausalGraph(listOf("z" to "x", "z" to "y", "x" to "y"))
        val table = ObservedTable(listOf("z", "x", "y"),
            mapOf(listOf(0, 0, 0) to 4.0, listOf(1, 1, 1) to 6.0))
        assertTrue(CausalEffect(graph, table).of("x", "y") is EffectAnswer.Unknown)
    }

    @Test fun counterfactualRetainsTheIndividualResidual() {
        val model = ScenarioModel(mapOf("x" to Equation(0.0),
            "y" to Equation(3.0, mapOf("x" to 2.0))))
        val outcome = model.wouldHaveBeen(mapOf("x" to 4.0, "y" to 16.0), mapOf("x" to 1.0))
        assertEquals(10.0, outcome.getValue("y"), 0.0)
    }

    @Test fun malformedTypedModelReplyIsNotAValidVote() {
        val nonString = """{"answer":{"value":"yes"},"assumptions":[]}"""
        val missingList = """{"answer":"yes","assumptions":"none"}"""
        assertNull(ModelPaths.parse(nonString, "family"))
        assertNull(ModelPaths.parse(missingList, "family"))
    }

    @Test fun sharedFamilyAgreementIsDiscounted() {
        val same = Agreement.effectiveVotes(listOf(4), 0.5)
        val independent = Agreement.effectiveVotes(listOf(1, 1, 1, 1), 0.5)
        assertTrue(same < independent)
        assertFalse(same <= 0.0)
    }

    @Test fun logicalNegationMustNotBecomeThePositiveProposition() {
        assertNotEquals(AnswerKey.of("!true"), AnswerKey.of("true"))
        assertNotEquals(AnswerKey.of("!ready"), AnswerKey.of("ready"))
    }

    @Test fun originalOneCallStopInvariantDiscardsLateAnswer() = runBlocking {
        var calls = 0
        var checks = 0
        val book = StrategyBook()
        val engine = MetacognitiveEngine(
            PathRunner { _, _ -> calls++; PathAnswer("7", "family") },
            AnswerChecker { checks++; Check(true, true, "unused") },
            book = book, stopped = { calls >= 1 }
        )
        val result = engine.solve(TaskProfile(TaskKind.LOGIC))
        assertEquals(1, calls)
        assertEquals(0, checks)
        assertEquals(Verdict.STOPPED, result.verdict)
        assertNull(result.answer)
        assertTrue(book.snapshot().isEmpty())
    }

    @Test fun missingOrUntypedAssumptionsAreNotVotes() {
        assertNull(ModelPaths.parse("""{"answer":"yes"}""", "family"))
        assertNull(ModelPaths.parse("""{"answer":"yes","assumptions":[17]}""", "family"))
        assertEquals("yes", ModelPaths.parse("""{"answer":"yes","assumptions":[]}""", "family")?.answer)
    }

    @Test fun contradictoryTextAfterFinalJsonIsNotAValidVote() {
        val reply = """{"answer":"yes","assumptions":[]} Correction: no."""
        assertNull(ModelPaths.parse(reply, "family"))
    }
}
