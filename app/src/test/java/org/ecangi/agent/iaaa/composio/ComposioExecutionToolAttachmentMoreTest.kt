package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.call
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.ready
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.request
import org.ecangi.agent.iaaa.composio.ComposioToolFixtures.tool
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioExecutionToolAttachmentMoreTest {
    @Test fun attachmentRequestsAreCheckedBeforeAnyDispatch() {
        assertEquals("ATTACHMENT_SAFE_REQUEST_REQUIRED", call(request(GmailAttachmentRequest.SLUG), ready()))
        val valid = JSONObject().put("operation", "read").put("message_id", "msg_123456").put("filename", "a.pdf")
        assertEquals("ATTACHMENT_UNAVAILABLE", call(request(GmailAttachmentRequest.SLUG, valid), ready()))
    }

    @Test fun anAttachmentFilenameIsOnlyAllowedOnAWellFormedReply() {
        val named = JSONObject().put("attachment_filename", "a.pdf")
        assertEquals("INVALID_ATTACHMENT_REPLY", call(request("GMAIL_FETCH_EMAILS", named), ready()))
        val notText = JSONObject().put("attachment_filename", 5)
        assertEquals("INVALID_ATTACHMENT_REPLY", call(request(GmailWriteIntent.REPLY_SLUG, notText), ready()))
        assertEquals("INVALID_ATTACHMENT_REPLY", call(request(GmailWriteIntent.REPLY_SLUG, named), ready()))
    }

    @Test fun rawAttachmentPayloadsOnSendAndReplyAreRefused() {
        val raw = JSONObject().put("attachment", JSONObject().put("name", "a.pdf"))
        assertEquals("ATTACHMENT_SAFE_REQUEST_REQUIRED", call(request(GmailWriteIntent.SEND_SLUG, raw), ready()))
        assertEquals("ATTACHMENT_SAFE_REQUEST_REQUIRED", call(request(GmailWriteIntent.REPLY_SLUG, raw), ready()))
    }

    @Test fun aSelfCheckSessionWithoutPaidCallsIsBlocked() {
        val context = ready() + SelfCheckBoundary.Session()
        assertEquals(SelfCheckBoundary.BLOCKED, call(request("SOME_TOOL"), context))
    }

    @Test fun theToolDeclaresItsNameAndBothRequiredFields() {
        val definition = tool().definition
        assertEquals(ComposioExecutionTool.NAME, definition.name)
        assertEquals("composio_execute", ComposioExecutionTool.NAME)
        val required = definition.parameters.getJSONArray("required")
        assertEquals(2, required.length())
        assertTrue(definition.parameters.toString().contains("tool_slug"))
    }
}
