package org.ecangi.agent.iaaa.composio
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class GmailIntentFinishTest {
    @Test fun unavailableThreadDoesNotInvokeTheModelAndIncompleteReadRemainsLabeled() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                assertFalse(messages.toString().contains("fixture_thread"))
                return ModelTurn("Fixture summary.")
            }
        }
        fun record(data: JSONObject) = ToolExecutionRecord("r", GmailTools.THREAD, true,
            JSONObject().put("toolkit","gmail").put("slug",GmailReadSummary.THREAD_SLUG)
                .put("success",true).put("read_only",true).put("result_type","completed").put("data",data).toString())
        suspend fun answer(r: ToolExecutionRecord) = GmailIntentFinish.finishRead(
            r, GmailEnding(listOf(r),provider,"Read the mail",1,false))
        val unavailable = answer(record(JSONObject().put("thread_data_unavailable",true)))
        assertEquals(0, calls)
        assertTrue(unavailable.text.contains("unavailable"))
        val partial = answer(record(JSONObject().put("thread_id","fixture_thread")
            .put("messages",JSONArray().put(JSONObject().put("body_truncated",true)))))
        assertEquals(1, calls)
        assertTrue(partial.text.contains("Fixture summary."))
        assertTrue(partial.text.contains("unavailable or truncated"))
    }
}
