package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject

internal object GmailFinishFixtures {
    class Fixed(private val turn: ModelTurn?, private val boom: Boolean = false) : LLMProvider {
        var calls = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            if (boom) error("fixture")
            return turn ?: ModelTurn(null)
        }
    }

    fun ending(records: List<ToolExecutionRecord>, provider: LLMProvider, question: String = "Read it",
               envelope: Boolean = false) = GmailEnding(records, provider, question, 2, envelope)

    fun threadRecord(data: JSONObject) = ToolExecutionRecord("r", GmailTools.THREAD, true,
        JSONObject().put("toolkit", "gmail").put("slug", GmailReadSummary.THREAD_SLUG).put("success", true)
            .put("read_only", true).put("result_type", "completed").put("data", data).toString())

    fun attachRecord(receipt: JSONObject, ok: Boolean = true) =
        ToolExecutionRecord("a", ComposioExecutionTool.NAME, ok, receipt.toString())

    fun attachReceipt(data: JSONObject?): JSONObject = JSONObject().put("success", true).apply {
        if (data != null) put("data", data)
    }
}
