package org.ecangi.agent.iaaa.composio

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
}
