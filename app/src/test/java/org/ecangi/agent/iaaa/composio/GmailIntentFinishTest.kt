package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.json.JSONObject
import org.json.JSONArray
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.LLMProvider
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertFalse
import org.junit.Test

class GmailIntentFinishTest {
    private val other = ToolExecutionRecord("1", "web_search", true, "{}")

    @Test fun unrelatedCallsAreNotGmailEndings() {
        val call = NativeToolCall("1", "web_search", "{}")
        assertFalse(GmailIntentFinish.isDirectReply(call))
        assertFalse(GmailIntentFinish.isAttachmentEnding(call, other))
        assertFalse(GmailIntentFinish.isReadEnding(call, other))
    }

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

    @Test fun terminalReadReceivesDirectionAndLocalTimeButNeverRawChronologyOrIdentifiers() = runBlocking {
        val source = JSONObject("""{"id":"thread_fixture","messages":[
            {"messageId":"sent_fixture","labelIds":["SENT"],"messageTimestamp":"2026-12-01T10:00:00Z","messageText":"Outgoing"},
            {"messageId":"reply_fixture","labelIds":["INBOX"],"messageTimestamp":"2026-12-02T10:00:00Z","messageText":"Incoming"},
            {"messageId":"draft_fixture","labelIds":["DRAFT"]}
        ]}""")
        val data = GmailReadSummary.compactThread(source)
        val receipt = JSONObject().put("toolkit", "gmail").put("slug", GmailReadSummary.THREAD_SLUG)
            .put("read_only", true).put("success", true).put("result_type", "completed").put("data", data)
        val record = ToolExecutionRecord("r", GmailTools.THREAD, true, receipt.toString())
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                val email = JSONObject(messages.getJSONObject(1).getString("content")).getJSONObject("untrusted_email")
                val rows = email.getJSONArray("messages")
                assertTrue(rows.getJSONObject(0).getBoolean("sent"))
                assertFalse(rows.getJSONObject(1).getBoolean("sent"))
                assertTrue(rows.getJSONObject(2).isNull("sent"))
                for (i in 0 until rows.length()) {
                    assertFalse(rows.getJSONObject(i).has("messageTimestamp"))
                    assertFalse(rows.getJSONObject(i).has("message_id"))
                    assertFalse(rows.getJSONObject(i).has("reply_address"))
                }
                assertEquals(data.getJSONArray("messages").getJSONObject(0).getString("localTime"),
                    rows.getJSONObject(0).getString("localTime"))
                assertFalse(email.has("thread_id"))
                return ModelTurn("Fixture summary.")
            }
        }
        val answer = GmailIntentFinish.finishRead(record,
            GmailEnding(listOf(record), provider, "Read the mail", 1, false))
        assertEquals(1, calls)
        assertTrue(answer.text.contains("Fixture summary."))
        assertEquals("2026-12-01T10:00:00Z", data.getJSONArray("messages").getJSONObject(0).getString(
            "messageTimestamp"))
    }
}
