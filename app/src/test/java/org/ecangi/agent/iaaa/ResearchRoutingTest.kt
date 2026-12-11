package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ResearchRoutingTest {
    private class Script(private val answers: List<String>) : LLMProvider {
        val choices = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            prompts += messages.getJSONObject(messages.length() - 1).getString("content")
            choices += toolChoice
            return ModelTurn(answers[choices.size - 1])
        }
    }
    private fun envelope(answer: String) = org.json.JSONObject().put("mode", "chat")
        .put("answer", answer).put("citations", JSONArray()).toString()
    @Test fun clarificationNeedsNoResearchCorrection() = runBlocking {
        val answer = envelope("ما الموضوع الذي تقصده؟")
        val script = Script(listOf(answer))
        val result = NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("هل انت على اطلاع بما يجري الان", envelopeMode = true)
        assertEquals(answer, result.text)
        assertTrue(result.toolResults.isEmpty())
        assertEquals(listOf("auto"), script.choices)
    }
    @Test fun weakCorrectionKeepsAuto() = runBlocking {
        val answer = envelope("Birds migrate for food.")
        val script = Script(listOf(answer, answer))
        NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("Why do birds migrate?", envelopeMode = true)
        assertEquals(listOf("auto", "auto"), script.choices)
        // P5 (owner, Dec 10 2026): his own memory is checked before any web research or clarification question.
        assertEquals("About his LAST message only. If it is an instruction or a preference rather than a question, do what it asks and do not research. Otherwise first call recall with the question: if the owner's memory answers it, answer from it. Otherwise research now with web_search and read_web_page; if the request has no clear subject, ask ONE short clarification question instead. " + org.ecangi.agent.iaaa.cognitive.DeepThinking.RESEARCH + " Never mention memory, searching or this instruction to the owner.", script.prompts.last())
    }
    @Test fun attachmentDoesNotTriggerResearch() = runBlocking {
        val answer = envelope("The budget is 1250000.")
        val script = Script(listOf(answer))
        NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("User question: Read the file\nAttached content: budget 1250000", envelopeMode = true)
        assertEquals(listOf("auto"), script.choices)
    }
    @Test fun researchHistoryMakesShortFollowupStrong() = runBlocking {
        val answer = envelope("Unknown.")
        val script = Script(listOf(answer, answer))
        NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("Sidon?", context = listOf("assistant" to "{\"mode\":\"research\"}\nBeirut population"),
                envelopeMode = true)
        assertEquals(listOf("auto", "required"), script.choices)
    }

    private fun revisionRun(keepOriginal: Boolean): String = runBlocking {
        val original = envelope("Original answer.")
        val revised = envelope("Revised answer.")
        val script = Script(listOf(original, revised))
        NativeToolOrchestrator(script, emptyList(), emptyMap(),
            reviewer = { text, _ -> if (text == original) "Revise." else null },
            preferOriginal = { before, _, _ -> keepOriginal && before == original })
            .run("Hello there", envelopeMode = true).text
    }

    @Test fun worseRevisionIsDiscarded() = assertEquals(envelope("Original answer."), revisionRun(true))

    @Test fun betterRevisionIsKept() = assertEquals(envelope("Revised answer."), revisionRun(false))

    /** Owner's test, Dec 11 2026: an instruction after a research answer is not researched; a short follow-up question is. */
    @Test fun anInstructionAfterResearchIsNotResearched() {
        org.junit.Assert.assertNotEquals(org.ecangi.agent.iaaa.cite.ResearchNeed.Route.RESEARCH_STRONG, org.ecangi.agent.iaaa.cite.ResearchNeed.route("من الآن فصاعداً، عندما أطلب ملخصاً، أعطني ثلاث نقاط فقط", false, true))
        assertEquals(org.ecangi.agent.iaaa.cite.ResearchNeed.Route.RESEARCH_STRONG, org.ecangi.agent.iaaa.cite.ResearchNeed.route("وكم كان السعر الشهر الماضي؟", false, true))
    }
}
