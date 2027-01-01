package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightAdaptersTest {
    private val prompt = GenerationPrompt("system rules", "GOAL: g\nOWNER FACT [mem:1]: secret bakery detail",
        "GOAL: g\nSUCCESS: s", "en", 3, 0.1)
    private val ideas = """[{"title":"A","mechanism":"m","why_overlooked":"w","first_step":"f","risk":"r","probability":0.05}]"""

    @Test fun geminiReceivesOnlyThePublicBriefNeverOwnerFacts() = runBlocking {
        var sent = ""
        val gemini = GeminiCandidateProvider({ body -> sent = body
            JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", ideas)))))).toString() }, { true })
        val out = gemini.propose(prompt)
        assertEquals("A", out.single().title)
        assertTrue(sent.contains("GOAL: g") && !sent.contains("OWNER FACT") && !sent.contains("secret bakery"))
    }

    @Test fun anUnavailableProviderReportsItselfSoTheEngineSkipsIt() {
        assertFalse(GeminiCandidateProvider({ "" }, { false }).available())
        assertFalse(LlmCandidateProvider("deepseek", object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn(null)
        }) { false }.available())
    }

    @Test fun theServiceThatReallyAnsweredIsNamed() {
        var free: String? = null
        val ideas = LlmCandidateProvider("deepseek", object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn(null)
        }, { free })
        assertEquals("deepseek", ideas.id)
        free = "Groq"
        assertEquals("Groq", ideas.id)
    }

    @Test fun aCutOffOrToolCallReplyGivesNoIdeasInsteadOfGuessedOnes() = runBlocking {
        val cut = LlmCandidateProvider("deepseek", object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(ideas, finishReason = "length")
        })
        assertTrue(cut.propose(prompt).isEmpty())
        var user = ""
        val ok = LlmCandidateProvider("deepseek", object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                user = messages.getJSONObject(1).getString("content"); return ModelTurn(ideas)
            }
        })
        assertEquals(1, ok.propose(prompt).size)
        assertTrue(user.contains("OWNER FACT"))
    }
}
