package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** X-04, COU-02, MCP-05: what a member or a server said is shown to the owner but never reaches a model again. */
class ReceiptProvenanceTest {
    private val marker = "SYNTHETIC-MARKER-5521"

    private fun answerWithReceipts(): AgentAnswer {
        val council = JSONObject().put("success", true).put("verdict", "NO_DIFFERENCE_FOUND")
            .put("shared_words_percent", 50).put("members", JSONArray().put(JSONObject().put("name", "A")
                .put("untrusted_answer", "claim $marker")))
        val mcp = JSONObject().put("native_status", "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED")
            .put("server", "Docs").put("tool", "write").put("untrusted_server_text", "server says $marker")
        return AgentAnswer("{}", listOf(ToolExecutionRecord("1", "council_ask", true, council.toString()),
            ToolExecutionRecord("2", "mcp_act", true, mcp.toString())), 1)
    }

    @Test fun theOwnerSeesTheReceiptsAndTheNextModelRequestDoesNot() = runBlocking {
        val notice = CouncilReceipt.notice(answerWithReceipts())
        assertTrue("the owner sees what was said", notice.contains(marker))
        val history = listOf("user" to "ask the council", "assistant" to "$notice\n\nThe models roughly agree.")
        val bodies = mutableListOf<String>()
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                bodies += messages.toString(); return ModelTurn("ok")
            }
        }
        NativeToolOrchestrator(provider, emptyList(), emptyMap()).run("and then?", history)
        assertTrue(bodies.isNotEmpty())
        assertFalse("the receipt text never reaches the model", bodies.any { it.contains(marker) })
        assertTrue("the answer itself still does", bodies.any { it.contains("The models roughly agree.") })
    }

    @Test fun suggestionsAndSummariesAreBuiltWithoutTheReceipt() {
        val notice = CouncilReceipt.notice(answerWithReceipts())
        val prompt = ChatSuggestions.prompt("question", "$notice\n\nplain answer").toString()
        assertFalse(prompt.contains(marker)); assertTrue(prompt.contains("plain answer"))
        val summary = org.ecangi.agent.iaaa.deepmemory.outboundSummary(null,
            listOf("assistant" to "$notice\n\nplain answer"))
        assertFalse(summary.toString().contains(marker))
    }

    @Test fun theBackupModelNeverSeesTheReceiptEither() {
        val notice = CouncilReceipt.notice(answerWithReceipts())
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "q"))
            .put(JSONObject().put("role", "assistant").put("content", "$notice\n\nplain answer"))
            .put(JSONObject().put("role", "user").put("content", "and then?"))
        assertFalse(org.ecangi.agent.iaaa.governance.OutboundPolicy.forFallback(messages).toString().contains(marker))
    }
}
