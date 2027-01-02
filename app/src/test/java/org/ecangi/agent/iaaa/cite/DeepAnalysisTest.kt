package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        val provider = Fixed("Here is my review:\n- The growth claim ignores the 2020 base effect.\n- No " +
            "counter-evidence.\nThanks")
        val message = DeepAnalysis.critique(provider, "Report text")!!
        assertTrue(message.contains("- The growth claim ignores the 2020 base effect."))
        assertTrue(message.contains("- No counter-evidence."))
        assertFalse(message.contains("Thanks"))
        assertTrue(message.endsWith(ChatPrompts.SAME_FORM))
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

    @Test fun critiqueForbidsMentioningTheReviewer() = runBlocking {
        val message = DeepAnalysis.critique(Fixed("- Missing counter-evidence."), "Report")!!
        assertTrue(message.contains("Never mention this review"))
    }
}
