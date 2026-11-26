package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DeepAnalysisTest {
    private class Fixed(private val reply: String?, private val fail: Boolean = false) : LLMProvider {
        var calls = 0
        var tools = -1
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            this.tools = tools.length()
            if (fail) throw java.io.IOException("DeepSeek HTTP 503")
            return ModelTurn(reply)
        }
    }

    @Test fun onlyLongReportsGetACritic() {
        assertTrue(DeepAnalysis.needsCritic("short", 12))
        assertTrue(DeepAnalysis.needsCritic("x".repeat(2600), 2))
        assertFalse(DeepAnalysis.needsCritic("short", 3))
    }

    @Test fun criticPointsBecomeARevisionRequest() = runBlocking {
        val provider = Fixed("Here is my review:\n- The growth claim ignores the 2020 base effect.\n- No counter-evidence.\nThanks")
        val message = DeepAnalysis.critique(provider, "Report text")!!
        assertTrue(message.contains("- The growth claim ignores the 2020 base effect."))
        assertTrue(message.contains("- No counter-evidence."))
        assertFalse(message.contains("Thanks"))
        assertTrue(message.endsWith("Answer with the same JSON envelope."))
        assertEquals(0, provider.tools)
    }

    @Test fun noneOrFailureMeansNoCritique() = runBlocking {
        assertNull(DeepAnalysis.critique(Fixed("NONE"), "Report"))
        assertNull(DeepAnalysis.critique(Fixed("No bullets here."), "Report"))
        assertNull(DeepAnalysis.critique(Fixed(null, fail = true), "Report"))
    }

    @Test fun methodLabelsHypothesesAndAsksForCounterEvidence() {
        assertTrue(DeepAnalysis.METHOD.contains("evidence against the obvious answer"))
        assertTrue(DeepAnalysis.METHOD.contains("labelled as a hypothesis"))
        assertFalse(ChatPrompts.system("CAPS", "2026-11-26", "Asia/Beirut").contains(DeepAnalysis.METHOD))
    }

    @Test fun onlyExplicitAnalysisRequestsAreDeep() {
        assertTrue(DeepAnalysis.isDeep("ادرس وضع الطاقة الشمسية في لبنان في تقرير مختصر"))
        assertTrue(DeepAnalysis.isDeep("Analyze how Lebanon's electricity supply changed between 2019 and 2024."))
        assertTrue(DeepAnalysis.isDeep("Dois-je investir dans l'immobilier à Beyrouth ?"))
        assertFalse(DeepAnalysis.isDeep("كم عدد سكان لبنان حسب أحدث تقدير للأمم المتحدة؟"))
        assertFalse(DeepAnalysis.isDeep("Compare the monthly minimum wage in France, Spain and Germany in 2025."))
    }

    @Test fun methodIsAddedAsASystemMessageOnlyForDeepRequests() {
        val base = JSONArray().put(org.json.JSONObject().put("role", "system").put("content", "base"))
        assertEquals(1, DeepAnalysis.systemFor("What is the capital of France?", base).length())
        val deep = DeepAnalysis.systemFor("Analyze the Lebanese banking crisis", base)
        assertEquals(2, deep.length())
        assertEquals(DeepAnalysis.METHOD, deep.getJSONObject(1).getString("content"))
        assertEquals(1, base.length())
    }

    @Test fun critiqueForbidsMentioningTheReviewer() = runBlocking {
        val message = DeepAnalysis.critique(Fixed("- Missing counter-evidence."), "Report")!!
        assertTrue(message.contains("Never mention this review"))
    }
}
