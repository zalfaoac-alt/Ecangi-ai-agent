package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.Fixed
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.ending
import org.ecangi.agent.iaaa.composio.GmailFinishFixtures.threadRecord
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailIntentFinishWriteMoreTest {
    private fun writeText(code: String?, verdict: StepVerifier.Status?, ok: Boolean, extra: String = ""): String {
        val receipt = JSONObject()
        if (code != null) receipt.put("error", JSONObject().put("code", code))
        if (extra.isNotEmpty()) receipt.put("result_type", extra)
        val record = ToolExecutionRecord("w", ComposioExecutionTool.NAME, ok, receipt.toString(),
            actionVerdict = verdict?.let { StepVerifier.Verdict(it, "r") })
        val proposal = NativeToolCall("p", GmailWriteIntent.SEND, "{}")
        return GmailIntentFinish.finishWrite(proposal, record, ending(listOf(record), Fixed(null)))!!.text
    }

    @Test fun aWriteEndsWithANativeOutcome() {
        assertTrue(writeText("DENIED_OR_TIMED_OUT", null, false).startsWith("Nothing was sent"))
        assertTrue(writeText("STOPPED", StepVerifier.Status.EXECUTED, true).startsWith("Nothing was sent"))
        assertTrue(writeText(null, StepVerifier.Status.UNCONFIRMED, true).startsWith("Send outcome unknown"))
        assertTrue(writeText(null, null, false, "OUTCOME_UNKNOWN").startsWith("Send outcome unknown"))
        assertTrue(writeText(null, StepVerifier.Status.EXECUTED, true).startsWith("Gmail reported completion"))
        assertEquals("Gmail did not confirm sending.", writeText(null, StepVerifier.Status.EXECUTED, false))
        assertEquals("Gmail did not confirm sending.", writeText(null, StepVerifier.Status.FAILED, true))
    }

    @Test fun anUnrelatedProposalIsNotAWriteEnding() {
        val record = ToolExecutionRecord("w", "web_search", true, "{}")
        val proposal = NativeToolCall("p", "web_search", "{}")
        assertNull(GmailIntentFinish.finishWrite(proposal, record, ending(listOf(record), Fixed(null))))
        val reply = NativeToolCall("p", ComposioExecutionTool.NAME, JSONObject()
            .put("tool_slug", GmailWriteIntent.REPLY_SLUG)
            .put("arguments", JSONObject().put("attachment_filename", "a.pdf")).toString())
        assertTrue(GmailIntentFinish.isDirectReply(reply))
        val plain = NativeToolCall("p", ComposioExecutionTool.NAME, JSONObject()
            .put("tool_slug", GmailWriteIntent.REPLY_SLUG).put("arguments", JSONObject()).toString())
        assertFalse(GmailIntentFinish.isDirectReply(plain))
        assertFalse(GmailIntentFinish.isDirectReply(NativeToolCall("p", ComposioExecutionTool.NAME, "not json")))
        val wrapped = ending(listOf(record), Fixed(null))
        assertNull(GmailIntentFinish.finishWrite(NativeToolCall("p", "other", "{}"), record, wrapped))
    }

    @Test fun attachmentAndReadEndingsAreRecognised() {
        val record = ToolExecutionRecord("w", "web_search", true, "{}")
        assertTrue(GmailIntentFinish.isAttachmentEnding(NativeToolCall("p", "gmail_read_attachment", "{}"), record))
        assertTrue(GmailIntentFinish.isAttachmentEnding(NativeToolCall("p", "gmail_save_attachment", "{}"), record))
        val viaSlug = ToolExecutionRecord("w", ComposioExecutionTool.NAME, true,
            JSONObject().put("slug", GmailAttachmentRequest.SLUG).toString())
        assertTrue(GmailIntentFinish.isAttachmentEnding(NativeToolCall("p", "x", "{}"), viaSlug))
        assertTrue(GmailIntentFinish.isReadEnding(NativeToolCall("p", GmailIntentExecution.NAME, "{}"), record))
        assertTrue(GmailIntentFinish.isReadEnding(NativeToolCall("p", "x", "{}"),
            ToolExecutionRecord("w", GmailTools.THREAD, true, "{}")))
        assertTrue(GmailIntentFinish.isReadEnding(NativeToolCall("p", "x", "{}"),
            threadRecord(JSONObject().put("thread_id", "t")).copy(name = ComposioExecutionTool.NAME)))
        assertFalse(GmailIntentFinish.isReadEnding(NativeToolCall("p", "x", "{}"), viaSlug))
    }
}
