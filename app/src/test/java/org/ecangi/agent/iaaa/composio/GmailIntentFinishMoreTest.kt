package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.Fixed
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.attachReceipt
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.attachRecord
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.ending
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.threadRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailIntentFinishMoreTest {
    @Test fun aReadWithNoModelTextFallsBackToUnavailable() = runBlocking {
        val record = threadRecord(JSONObject().put("thread_id", "t").put("more", true))
        val silent = Fixed(ModelTurn(null))
        val answer = GmailIntentFinish.finishRead(record, ending(listOf(record), silent))
        assertEquals(1, silent.calls)
        assertTrue(answer.text, answer.text.contains("Gmail read failed"))
        assertTrue(answer.text, answer.text.contains("unavailable or truncated"))
        assertEquals(3, answer.modelRounds)
    }

    @Test fun aThrowingJsonLookingOrLengthCutSummaryIsNotShown() = runBlocking {
        val record = threadRecord(JSONObject().put("thread_id", "t"))
        val toolTurn = ModelTurn("x", listOf(NativeToolCall("1", "web_search", "{}")))
        listOf(Fixed(null, boom = true), Fixed(ModelTurn("{\"a\":1}")),
            Fixed(ModelTurn("text", finishReason = "length")), Fixed(ModelTurn("   ")), Fixed(toolTurn))
            .forEach { provider ->
                val answer = GmailIntentFinish.finishRead(record, ending(listOf(record), provider))
                assertTrue(answer.text, answer.text.contains("Gmail read failed"))
                assertFalse(answer.text.contains("unavailable or truncated"))
            }
    }

    @Test fun anArabicReadFailureAndEnvelopeWrapping() = runBlocking {
        val record = threadRecord(JSONObject().put("thread_data_unavailable", true))
        val provider = Fixed(ModelTurn("never used"))
        val answer = GmailIntentFinish.finishRead(record,
            ending(listOf(record), provider, "اقرأ الرسالة", true))
        assertEquals(0, provider.calls)
        val json = JSONObject(answer.text)
        assertEquals("chat", json.getString("mode"))
        assertTrue(json.getString("answer").contains("تعذّرت"))
        assertEquals(0, json.getJSONArray("claimed_actions").length())
        assertEquals(2, answer.modelRounds)
    }

    @Test fun aSavedAttachmentReportsTheReadBackAndKeepsTheSummaryOnTheRecord() = runBlocking {
        val data = JSONObject().put("saved", true).put("readBack", true).put("filename", "a.pdf")
        val record = attachRecord(attachReceipt(data))
        val other = ToolExecutionRecord("z", "web_search", true, "{}")
        val answer = GmailIntentFinish.finishAttachment(record,
            ending(listOf(other, record), Fixed(null), "Save the attachment"))
        assertEquals("Attachment saved and read back in Downloads: a.pdf", answer.text)
        assertEquals(2, answer.modelRounds)
        assertNull(answer.toolResults[0].localConnectorSummary)
        assertEquals(answer.text, answer.toolResults[1].localConnectorSummary)
    }

    @Test fun aFailedAttachmentCarriesTheErrorCode() = runBlocking {
        val receipt = JSONObject().put("success", false).put("error", JSONObject().put("code", "E_FAIL"))
        val record = attachRecord(receipt, ok = false)
        val answer = GmailIntentFinish.finishAttachment(record, ending(listOf(record), Fixed(null)))
        assertEquals("The attachment operation did not complete. (E_FAIL)", answer.text)
        val noData = attachRecord(attachReceipt(null))
        assertEquals("The attachment operation did not complete.",
            GmailIntentFinish.finishAttachment(noData, ending(listOf(noData), Fixed(null))).text)
        val plain = attachRecord(attachReceipt(JSONObject().put("saved", true)))
        assertEquals("The attachment operation did not complete.",
            GmailIntentFinish.finishAttachment(plain, ending(listOf(plain), Fixed(null))).text)
    }

    @Test fun anExtractedAttachmentIsSummarisedAndPartialCoverageIsLabelled() = runBlocking {
        val data = JSONObject().put("untrusted_text", "body").put("coverage",
            JSONObject().put("unread_pages", JSONArray().put(3)))
        val record = attachRecord(attachReceipt(data))
        val provider = Fixed(ModelTurn("Attachment summary."))
        val answer = GmailIntentFinish.finishAttachment(record, ending(listOf(record), provider))
        assertEquals(1, provider.calls)
        assertTrue(answer.text, answer.text.startsWith("Attachment summary."))
        assertTrue(answer.text, answer.text.contains("Partial reading"))
        assertEquals(3, answer.modelRounds)
        val complete = attachRecord(attachReceipt(JSONObject().put("untrusted_text", "body")))
        val full = GmailIntentFinish.finishAttachment(complete, ending(listOf(complete), Fixed(ModelTurn("All."))))
        assertEquals("All.", full.text)
        val after = attachRecord(attachReceipt(JSONObject().put("untrusted_text", "b")
            .put("coverage", JSONObject().put("unread_after_page", 4))))
        assertTrue(GmailIntentFinish.finishAttachment(after, ending(listOf(after), Fixed(ModelTurn("S")))).text
            .contains("Partial reading"))
        val cut = attachRecord(attachReceipt(JSONObject().put("untrusted_text", "b").put("text_truncated", true)))
        assertTrue(GmailIntentFinish.finishAttachment(cut, ending(listOf(cut), Fixed(null))).text
            .contains("did not complete"))
    }
}
