package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * C5 Batch 2, AUD-01 [scripted provider + production path]: the bounded assessment runs through the production
 * verification (AnswerVerification.assemble); a scripted provider stands in for the model. No network.
 */
class SemanticJudgeTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val page = "Les exportations ont baissé de 5 % en 2024, selon les douanes. Le port a rouvert en mars."
    private val records = listOf(ToolExecutionRecord("r1", "read_web_page", true,
        JSONObject().put("success", true).put("sourceId", id).put("url", "https://douane.example.fr").put("text", page).toString()))

    private class Script(private val reply: (String) -> String?) : LLMProvider {
        var calls = 0
        val prompts = mutableListOf<String>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            val user = messages.getJSONObject(messages.length() - 1).getString("content")
            prompts += user
            return ModelTurn(reply(user) ?: throw IllegalStateException("provider down"))
        }
    }

    private fun envelope(answer: String, vararg quotes: String) = JSONObject().put("mode", "research").put("answer", answer)
        .put("citations", JSONArray(quotes.mapIndexed { i, q -> JSONObject().put("n", i + 1).put("sourceId", id).put("quote", q) })).toString()

    private fun segments(text: String) = (AnswerVerification.assemble(text, records, mapOf(id to page)) as ChatAnswerAssembler.Outcome.Verified).result.segments

    @Before fun clean() = SemanticSupport.clear()
    @After fun after() = SemanticSupport.clear()

    @Test fun aTranslationIsSupportedOnlyAfterAnAssessmentSaysTheQuoteStatesIt() = runBlocking {
        val text = envelope("Exports fell 5% in 2024 [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        assertEquals("support_not_established", segments(text).single().reason)
        val judge = Script { """{"items":[{"i":1,"verdict":"supported"}]}""" }
        assertEquals(1, SemanticJudge.assess(judge, text, records))
        val seg = segments(text).single()
        assertEquals(Status.SUPPORTED, seg.status)
        assertEquals("semantic_assessment", seg.basis)
        assertTrue("the quote is sent as evidence", judge.prompts.single().contains("Les exportations ont baissé"))
        assertEquals("already assessed: no second call", 0, SemanticJudge.assess(judge, text, records))
    }

    @Test fun eachNegativeVerdictKeepsTheSentenceUnverifiedWithItsReason() = runBlocking {
        val cases = mapOf("partial" to "partially_supported", "contradicted" to "contradicted_by_source",
            "unrelated" to "quote_does_not_support", "uncertain" to "uncertain_in_source")
        for ((verdict, reason) in cases) {
            SemanticSupport.clear()
            val text = envelope("Exports collapsed in 2024 [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
            SemanticJudge.assess(Script { """{"items":[{"i":1,"verdict":"$verdict"}]}""" }, text, records)
            val seg = segments(text).single()
            assertEquals(verdict, Status.UNVERIFIED, seg.status)
            assertEquals(verdict, reason, seg.reason)
        }
    }

    @Test fun anUnavailableOrUnreadableAssessmentIsNeverSupport() = runBlocking {
        val text = envelope("Exports fell 5% in 2024 [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        assertEquals(1, SemanticJudge.assess(Script { null }, text, records))
        assertEquals("support_not_established", segments(text).single().reason)
        SemanticJudge.assess(Script { "I think it is fine." }, text, records)
        assertEquals("support_not_established", segments(text).single().reason)
        SemanticJudge.assess(Script { """{"items":[{"i":1,"verdict":"fact"}]}""" }, text, records)
        assertEquals("a verdict of the wrong kind is ignored", "support_not_established", segments(text).single().reason)
    }

    @Test fun anUncitedSpecificFactIsUnverifiedAndAnalysisStays() = runBlocking {
        val text = envelope("Exports fell 5% in 2024 [1]. The customs office was moved to Tripoli last spring. " +
            "Inference: a weaker euro may explain part of the fall.", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        val judge = Script { p ->
            val n = Regex("\\[(\\d+)] SENTENCE: <<<(.*)>>>").findAll(p).map { it.groupValues[1] to it.groupValues[2] }.toList()
            JSONObject().put("items", JSONArray(n.map { (i, s) -> JSONObject().put("i", i.toInt()).put("verdict", when {
                s.startsWith("Exports") -> "supported"; s.startsWith("The customs") -> "fact"; else -> "analysis" }) })).toString()
        }
        SemanticJudge.assess(judge, text, records)
        val segs = segments(text)
        assertEquals(Status.SUPPORTED, segs[0].status)
        assertEquals(Status.UNVERIFIED, segs[1].status); assertEquals("uncited_fact", segs[1].reason)
        assertEquals(Status.PLAIN, segs[2].status)
    }

    @Test fun aChatAnswerOrADeterministicallyStatedOneNeedsNoCall() = runBlocking {
        val judge = Script { error("must not be called") }
        val chat = JSONObject().put("mode", "chat").put("answer", "Hello, how can I help?").put("citations", JSONArray()).toString()
        assertEquals(0, SemanticJudge.assess(judge, chat, emptyList()))
        val literal = envelope("Exports fell 5 % in 2024 [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        assertEquals(1, SemanticJudge.assess(Script { """{"items":[{"i":1,"verdict":"supported"}]}""" }, literal, records))
        // C5 final closure (GPT A): an attribution ("…, selon les douanes") is never dropped by the fast path, so only
        // the identical sentence is decided without the model; the attributed one is assessed.
        val attributed = envelope("Les exportations ont baissé de 5 % en 2024 [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        assertEquals(1, SemanticJudge.assess(Script { """{"items":[{"i":1,"verdict":"supported"}]}""" }, attributed, records))
        SemanticSupport.clear()
        val french = envelope("Les exportations ont baissé de 5 % en 2024, selon les douanes [1].", "Les exportations ont baissé de 5 % en 2024, selon les douanes.")
        assertEquals("same wording: decided without the model", 0, SemanticJudge.assess(judge, french, records))
        assertEquals("lexical", segments(french).single().basis)
        assertNull(segments(french).single().reason)
    }

    @Test fun savedCopiedAndSpokenTextCarriesTheLabel() = runBlocking {
        val text = envelope("Exports fell 5% in 2024 [1]. The port reopened in March [2].",
            "Les exportations ont baissé de 5 % en 2024, selon les douanes.", "Le port a rouvert en mars.")
        val result = (AnswerVerification.assemble(text, records, mapOf(id to page)) as ChatAnswerAssembler.Outcome.Verified).result
        assertEquals("Exports fell 5% in 2024. (not verified) The port reopened in March. (not verified)", AnswerAnnotator.labelled(result))
        assertEquals("ar", true, AnswerAnnotator.labelled(result, "كم انخفضت الصادرات؟").contains("(غير موثّق)"))
        SemanticJudge.assess(Script { """{"items":[{"i":1,"verdict":"supported"},{"i":2,"verdict":"supported"}]}""" }, text, records)
        val after = (AnswerVerification.assemble(text, records, mapOf(id to page)) as ChatAnswerAssembler.Outcome.Verified).result
        assertEquals("Exports fell 5% in 2024. The port reopened in March.", AnswerAnnotator.labelled(after))
    }

    @Test fun lebanonDollarRateQuestionRecoversMissingMarkerFromFetchedPageAndNamesSite() = runBlocking {
        val question = "ما هو سعر صرف الدولار في لبنان اليوم؟"
        // Synthetic offline fixture, not a live quote or a claim about today's actual exchange rate.
        val quote = "On December 10, 2026, one US dollar buys 89,500 Lebanese pounds."
        val url = "https://rates.example.test/lebanon"
        val fetched = listOf(ToolExecutionRecord("fx", "read_web_page", true,
            JSONObject().put("success", true).put("sourceId", id).put("url", url).put("text", quote).toString()))
        val raw = envelope("سعر صرف الدولار في لبنان هو 89,500 ليرة لبنانية.")
        val judge = Script { prompt ->
            assertTrue(prompt.contains(quote))
            """{"items":[{"i":1,"verdict":"supported"}]}"""
        }
        assertTrue(question.contains("اليوم"))
        assertEquals(1, SemanticJudge.assess(judge, raw, fetched))
        val result = (AnswerVerification.assemble(raw, fetched, mapOf(id to quote)) as ChatAnswerAssembler.Outcome.Verified).result
        val segment = result.segments.single()
        assertEquals(Status.SUPPORTED, segment.status)
        assertTrue(segment.markers.isNotEmpty())
        val groups = SourceGroups.fromResult(result, mapOf(id to url))
        assertEquals(url, groups.single().url)
        assertEquals(segment.markers, groups.single().numbers)
        assertTrue(CitedExport.build(result, mapOf(id to url)).contains(url))
        assertTrue(CitedExport.build(result, mapOf(id to url)).contains(quote))
    }

    @Test fun equalFigureFromFetchedPageAloneDoesNotEstablishAnUnrelatedClaim() = runBlocking {
        val quote = "The port reported 89,500 containers during the year."
        val fetched = listOf(ToolExecutionRecord("fx", "read_web_page", true,
            JSONObject().put("success", true).put("sourceId", id).put("text", quote).toString()))
        val raw = envelope("سعر صرف الدولار في لبنان هو 89,500 ليرة لبنانية.")
        val judge = Script { prompt ->
            assertTrue(prompt.contains(quote))
            """{"items":[{"i":1,"verdict":"unrelated"}]}"""
        }
        assertEquals(1, SemanticJudge.assess(judge, raw, fetched))
        val result = (AnswerVerification.assemble(raw, fetched, mapOf(id to quote)) as ChatAnswerAssembler.Outcome.Verified).result
        assertEquals(Status.UNVERIFIED, result.segments.single().status)
    }
}
