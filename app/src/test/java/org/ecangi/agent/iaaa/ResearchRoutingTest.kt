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
    @Test fun theModelDecidesResearchNoWordListForcesIt() = runBlocking {
        // Owner's phone, Dec 11 2026: «كم الساعة الآن؟» after a research answer was forced into research and searched
        // the previous topic (early sleep). A chat-mode answer to his last message now stands.
        val answer = envelope("الساعة 09:22.")
        val script = Script(listOf(answer))
        val result = NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("كم الساعة الآن؟", context = listOf("user" to "لخّص لي فوائد النوم المبكر",
                "assistant" to "{\"mode\":\"research\"}\nفوائد النوم المبكر"), envelopeMode = true)
        assertEquals(answer, result.text)
        assertEquals(listOf("auto"), script.choices)
    }
    @Test fun anInstructionIsNeverResearched() = runBlocking {
        val answer = envelope("تمّ.")
        val script = Script(listOf(answer))
        NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("من الآن فصاعداً، عندما أطلب ملخصاً أعطني ثلاث نقاط فقط", envelopeMode = true)
        assertEquals(listOf("auto"), script.choices)
    }
    @Test fun aResearchLabelWithoutReadingIsCorrectedOnceAboutTheLastMessage() = runBlocking {
        val claimed = org.json.JSONObject().put("mode", "research").put("answer", "The rate is 89,500.")
            .put("citations", JSONArray()).toString()
        val fixed = envelope("I could not check it.")
        val script = Script(listOf(claimed, fixed))
        NativeToolOrchestrator(script, emptyList(), emptyMap()).run("Dollar rate in Lebanon today?",
            envelopeMode = true)
        assertEquals(listOf("auto", "auto"), script.choices)
        assertEquals(RESEARCH_WITHOUT_READING, script.prompts.last())
        assertTrue(RESEARCH_WITHOUT_READING.contains("Never research an earlier topic"))
    }
    @Test fun attachmentDoesNotTriggerResearch() = runBlocking {
        val answer = envelope("The budget is 1250000.")
        val script = Script(listOf(answer))
        NativeToolOrchestrator(script, emptyList(), emptyMap())
            .run("User question: Read the file\nAttached content: budget 1250000", envelopeMode = true)
        assertEquals(listOf("auto"), script.choices)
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

    /** Owner's test, Dec 11 2026: an instruction after a research answer is not researched; a short follow-up question
     * is. */
    @Test fun aShortFollowUpQuestionAfterResearchIsResearched() {
        assertEquals(org.ecangi.agent.iaaa.cite.ResearchNeed.Route.RESEARCH_STRONG,
            org.ecangi.agent.iaaa.cite.ResearchNeed.route("وكم كان السعر الشهر الماضي؟", false, true))
    }
}
