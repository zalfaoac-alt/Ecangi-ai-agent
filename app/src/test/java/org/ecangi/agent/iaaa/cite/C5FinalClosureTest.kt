package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status as S
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * C5 final bounded closure (GPT directive on 3caaa5cb). Every case runs the production verification path of a real
 * turn: AnswerVerification.assemble -> ChatAnswerAssembler -> CitedAnswerVerifier, with tool records shaped as the real
 * tools write them (read_web_page pages, ArithmeticNativeTool receipts) and, for C, the production SemanticJudge.
 * Deterministic: no network, no live provider.
 */
class C5FinalClosureTest {
    @Before fun clean() = SemanticSupport.clear()

    private fun envelope(answer: String, cites: List<Triple<Int, String, String>> = emptyList()) =
        JSONObject().put("mode", "research").put("answer", answer)
            .put("citations", JSONArray(cites.map { JSONObject().put("n", it.first).put("sourceId",
                it.second).put("quote", it.third) }))
            .toString()

    private fun receipt(op: String, a: Number, b: Number, result: Number, id: String = "a-$op-$a-$b") =
        ToolExecutionRecord(id, "arithmetic", true, JSONObject().put("operation", op).put("a", a).put("b",
        b).put("result", result).toString())

    private fun segs(answer: String, pages: Map<String, String> = mapOf("s1" to "The port reopened in March 2025."),
                     cites: List<Triple<Int, String, String>> = emptyList(),
                     extra: List<ToolExecutionRecord> = emptyList(),
                     turn: String? = null): List<CitedAnswerVerifier.Segment> {
        val records = pages.keys.map { ToolExecutionRecord(it, "read_web_page", true, "{}") } + extra
        return (AnswerVerification.assemble(envelope(answer, cites), records, pages,
            turn = turn) as ChatAnswerAssembler.Outcome.Verified)
            .result.segments
    }

    private fun cited(claim: String, quote: String) =
        segs("$claim [1].", mapOf("s1" to quote), listOf(Triple(1, "s1", quote))).single()

    // ---------------- A: meaning-preserving literal verification ----------------

    @Test fun a_eightSemanticCounterexamplesAreNotSupported() {
        listOf("The customer paid the supplier for returned goods" to "The supplier paid the customer for returned goods.",
            "The driver shall enter the warehouse" to "The driver can enter the warehouse.",
            "The contract requires inspection" to "The contractor requires inspection.",
            "The customer paid the supplier" to "The customer was paid by the supplier.",
            "The truck carries apples and oranges" to "The truck carries apples or oranges.",
            "Drivers can enter the warehouse" to "Some drivers can enter the warehouse.",
            "The driver can enter the warehouse" to "The driver can enter the warehouse after inspection.",
            "The port is closed" to "The port was closed.")
            .forEach { (claim, quote) -> assertEquals(claim, S.UNVERIFIED, cited(claim, quote).status) }
    }

    @Test fun a_aQuestionNeverEstablishesAnAssertion() {
        // Same words, same order: only the question mark differs.
        val seg = cited("The port of Beirut is closed to all container ships this week",
            "The port of Beirut is closed to all container ships this week?")
        assertEquals(S.UNVERIFIED, seg.status)
        assertEquals("support_not_established", seg.reason)
        assertEquals(S.UNVERIFIED, cited("الميناء مغلق أمام جميع سفن الحاويات هذا الأسبوع",
            "الميناء مغلق أمام جميع سفن الحاويات هذا الأسبوع؟").status)
    }

    @Test fun a_meaningChangingArabicVocalizationIsNotLiteral() {
        // عُلِّمَ (was taught) and عَلِمَ (knew) differ only by vocalization.
        assertEquals(S.UNVERIFIED, cited("عَلِمَ الطالب الدرس في المدرسة الثانوية هذا العام",
            "عُلِّمَ الطالب الدرس في المدرسة الثانوية هذا العام.").status)
    }

    @Test fun a_canonicallyEquivalentUnicodeIsTheSameText() {
        val composed = "Le café a ouvert en 2024"                 // é as one code point
        val decomposed = "Le café a ouvert en 2024."          // e + combining acute
        assertEquals(S.SUPPORTED, cited(composed, decomposed).status)
    }

    @Test fun a_exactQuotationsStaySupportedAndAttributionIsNotRemoved() {
        assertEquals(S.SUPPORTED, cited("The driver can enter the warehouse",
            "The driver can enter the warehouse.").status)
        assertEquals(S.SUPPORTED, cited("ارتفعت الصادرات هذا العام", "ارتفعت الصادرات هذا العام.").status)
        // Dropping "the ministry said" changes who asserts it: decided by the assessment, not by the fast path.
        assertEquals("support_not_established", cited("Wheat output reached 4.2 million tonnes in 2024",
            "Wheat output reached 4.2 million tonnes in 2024, the ministry said.").reason)
    }

    @Test fun a_paraphraseAndTranslationGoThroughTheExistingAssessment() = runBlocking {
        val quote = "Les exportations ont baissé de 5 % en 2024, selon les douanes."
        val text = envelope("Exports fell 5% in 2024 [1].", listOf(Triple(1, "s1", quote)))
        val records = listOf(ToolExecutionRecord("s1", "read_web_page", true, "{}"))
        fun seg() = (AnswerVerification.assemble(text, records, mapOf("s1" to quote),
            turn = "t-a") as ChatAnswerAssembler.Outcome.Verified).result.segments.single()
        assertEquals("support_not_established", seg().reason)
        val judge = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn("""{"items":[{"i":1,"verdict":"supported"}]}""")
        }
        // The judge rebuilds sources from the records (no page text), so its items are given as the turn would.
        val first = (AnswerVerification.assemble(text, records, mapOf("s1" to quote),
            turn = "t-a") as ChatAnswerAssembler.Outcome.Verified).result
        val items = SemanticJudge.pending(first, SemanticJudge.scopeOf(records, "t-a"))
        SemanticJudge.parse(judge.complete(JSONArray(), JSONArray(), "none").content, items)
            .forEach { (item, v) -> SemanticSupport.remember(SemanticJudge.scopeOf(records, "t-a"), item.claim,
                item.quotes, v) }
        assertEquals(S.SUPPORTED, seg().status)
        assertEquals("semantic_assessment", seg().basis)
    }

    // ---------------- B: complete arithmetic evidence binding ----------------

    private fun calc(sentence: String, vararg receipts: ToolExecutionRecord) =
        segs(sentence, extra = receipts.toList()).single()

    @Test fun b_aShownCalculationMatchingItsReceiptIsDerived() {
        assertEquals(S.DERIVED, calc("2 × 3 = 6.", receipt("multiply", 2.0, 3.0, 6.0)).status)
        assertEquals("calculation", calc("2 × 3 = 6.", receipt("multiply", 2.0, 3.0, 6.0)).reason)
        assertEquals("repeated operands", S.DERIVED, calc("250 + 250 = 500.",
            receipt("add", 250.0, 250.0, 500.0)).status)
    }

    @Test fun b_wrongOperationWrongResultAndReversedOperandsAreNotDerived() {
        assertEquals(S.UNVERIFIED, calc("2 + 3 = 6.", receipt("multiply", 2.0, 3.0, 6.0)).status)
        assertEquals(S.UNVERIFIED, calc("2 × 3 = 7.", receipt("multiply", 2.0, 3.0, 6.0)).status)
        assertEquals(S.UNVERIFIED, calc("4 - 10 = 6.", receipt("subtract", 10.0, 4.0, 6.0)).status)
        assertEquals(S.DERIVED, calc("10 - 4 = 6.", receipt("subtract", 10.0, 4.0, 6.0)).status)
        assertEquals(S.UNVERIFIED, calc("2 / 8 = 4.", receipt("divide", 8.0, 2.0, 4.0)).status)
        assertEquals(S.DERIVED, calc("8 / 2 = 4.", receipt("divide", 8.0, 2.0, 4.0)).status)
    }

    @Test fun b_aCalculationNeverEstablishesAWorldClaim() {
        val r = receipt("multiply", 2.0, 3.0, 6.0)
        assertEquals(S.UNVERIFIED, calc("The port handled 6 cranes.", r).status)
        assertEquals(S.UNVERIFIED, calc("With 2 teams of 3, the port handled 6 cranes.", r).status)
        // A cited world claim whose figure is only a computed result is not supported by the calculation.
        val quote = "Each of the two terminals handled 2.4 million containers."
        assertTrue(S.SUPPORTED != segs("That is 4.8 million for two such terminals [1].", mapOf("s1" to quote),
            listOf(Triple(1, "s1", quote)), listOf(receipt("multiply", 2.4, 2.0, 4.8))).single().status)
    }

    @Test fun b_missingOperandsBindNothing() {
        assertEquals(S.UNVERIFIED, calc("The total is 6.", receipt("multiply", 2.0, 3.0, 6.0)).status)
        assertEquals(S.UNVERIFIED, calc("2 × 3 = 6.").status)
    }

    @Test fun b_distinctReceiptsWithTheSameResultAreAllKept() {
        val add = receipt("add", 3.0, 3.0, 6.0); val mul = receipt("multiply", 2.0, 3.0, 6.0)
        assertEquals(S.DERIVED, calc("3 + 3 = 6.", add, mul).status)
        assertEquals(S.DERIVED, calc("2 × 3 = 6.", add, mul).status)
        assertEquals(S.UNVERIFIED, calc("2 + 3 = 6.", add, mul).status)
    }

    @Test fun b_decimalsNegativesZeroAndScale() {
        assertEquals(S.DERIVED, calc("-1.5 - 2.25 = -3.75.", receipt("subtract", -1.5, 2.25, -3.75)).status)
        assertEquals(S.DERIVED, calc("0 × 7 = 0.", receipt("multiply", 0.0, 7.0, 0.0)).status)
        assertEquals("same value, other scale", S.DERIVED,
            calc("1.5 + 1.5 = 3.00.", receipt("add", 1.5, 1.5, 3.0)).status)
        assertEquals("sign matters", S.UNVERIFIED, calc("1.5 - 2.25 = 3.75.",
            receipt("subtract", -1.5, 2.25, -3.75)).status)
        assertEquals("no rounding tolerance", S.UNVERIFIED,
            calc("10 / 3 = 3.33.", receipt("divide", 10.0, 3.0, 10.0 / 3.0)).status)
    }

    @Test fun b_malformedOrIncompleteReceiptsAreIgnoredSafely() {
        fun raw(json: String) = ToolExecutionRecord("m", "arithmetic", true, json)
        listOf(raw("""{"operation":"add","a":2,"b":3}"""), raw("""{"operation":"pow","a":2,"b":3,"result":5}"""),
            raw("""{"operation":"add","a":"2","b":3,"result":5}"""), raw("""{"operation":"add","a":2,"b":3,"result":6}"""),
            raw("not json"), raw("""{"result":5}"""), ToolExecutionRecord("f", "arithmetic", false, """{"operation":"add","a":2,"b":3,"result":5}"""))
            .forEach { val seg = calc("2 + 3 = 5.", it);
                assertEquals(it.output + " " + seg.reason, S.UNVERIFIED, seg.status) }
    }

    // ---------------- C: verdict lifecycle ----------------

    private val page = "Exports rose sharply in 2024."
    private val text = envelope("Exports rose sharply in 2024 [1]. The minister is a reformist.",
        listOf(Triple(1, "s1", page)))
    private val records = listOf(ToolExecutionRecord("s1", "read_web_page", true, "{}"))
    private fun last(turn: String) = (AnswerVerification.assemble(text, records, mapOf("s1" to page), turn = turn)
        as ChatAnswerAssembler.Outcome.Verified).result.segments.last()
    private fun answering(verdict: String) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
            ModelTurn("""{"items":[{"i":1,"verdict":"$verdict"}]}""")
    }

    @Test fun c_aProviderReturningAfterCancellationPublishesNothing() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val stubborn = object : LLMProvider {   // ignores cancellation, then returns a verdict anyway
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { release.await() }
                return ModelTurn("""{"items":[{"i":1,"verdict":"analysis"}]}""")
            }
        }
        val job = launch(Dispatchers.Default + SemanticSupport.turnElement("c-cancel")) {
            SemanticJudge.assess(stubborn, text, records) }
        kotlinx.coroutines.delay(50); job.cancel(); release.complete(Unit); job.join()
        assertEquals("not_assessed", last("c-cancel").reason)
    }

    /** One owned turn as the callers run it: assessment inside the turn, then final assembly with the turn's id. */
    private suspend fun ownedTurn(verdict: String, between: suspend () -> Unit = {}): Pair<String, String?> {
        var id = ""
        val reason = AssessmentTurns.owned { turn ->
            id = turn
            withContext(Dispatchers.IO) { SemanticJudge.assess(answering(verdict), text, records) }   // inside run
            between()
            withContext(Dispatchers.Default) { last(turn).reason }                                    // reply
        }
        return id to reason
    }

    @Test fun c_verdictsLiveThroughReplyAndEndWithTheTurn() = runBlocking {
        val (turn, reason) = ownedTurn("fact")
        assertEquals("available at final assembly (no premature cleanup)", "uncited_fact", reason)
        assertEquals("ended with the turn", "not_assessed", last(turn).reason)
        assertEquals(0, SemanticSupport.liveScopes())
    }

    @Test fun c_aFailedTurnIsEnded() = runBlocking {
        var turn = ""
        try {
            AssessmentTurns.owned { t -> turn = t; SemanticJudge.assess(answering("fact"), text, records);
                error("model failed") }
        } catch (e: IllegalStateException) { assertEquals("model failed", e.message) }
        assertEquals("not_assessed", last(turn).reason)
        assertEquals(0, SemanticSupport.liveScopes())
    }

    @Test fun c_cancellationBetweenRunAndReplyLeavesNoOrphan() = runBlocking {
        var turn = ""
        val assessed = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            AssessmentTurns.owned { t ->
                turn = t
                withContext(Dispatchers.IO) { SemanticJudge.assess(answering("fact"), text, records) }
                assessed.complete(Unit)
                kotlinx.coroutines.awaitCancellation()   // Stop pressed after run returned, before reply
            }
        }
        assessed.await()
        assertEquals("present while the turn lives", "uncited_fact", last(turn).reason)
        job.cancel(); job.join()
        assertEquals("not_assessed", last(turn).reason)
        assertEquals(0, SemanticSupport.liveScopes())
        // A verdict that arrives after the turn ended is refused.
        SemanticSupport.remember(SemanticJudge.scopeOf(records, turn), "x y", emptyList(), SemanticSupport.Verdict.FACT)
        assertEquals(0, SemanticSupport.liveScopes())
    }

    @Test fun c_concurrentTurnsWithIdenticalRecordsAreIndependent() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val a = async(Dispatchers.Default) { ownedTurn("fact") { gate.await() } }
        val b = async(Dispatchers.Default) { ownedTurn("analysis") { gate.complete(Unit) } }
        val (ta, ra) = a.await(); val (tb, rb) = b.await()
        assertNotEquals(ta, tb)
        assertEquals("uncited_fact", ra)
        assertEquals("analysis is plain prose", null, rb)
        assertEquals(0, SemanticSupport.liveScopes())
    }

    @Test fun failedArithmeticTransportMustNotVerifyAnExpression() {
        val failed = receipt("add", 2.0, 3.0, 5.0).copy(transportSuccess = false)
        assertEquals(S.UNVERIFIED, calc("2 + 3 = 5.", failed).status)
    }

}

