package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GmailWriteIntentTest {
    @Test fun exactSendAndReplyMapToExistingConnectorWithoutChangingPayload() {
        val cases = listOf(
            Triple(GmailWriteIntent.SEND, GmailWriteIntent.SEND_SLUG,
                """{"recipient_email":"owner@example.test","subject":"Subject","body":"Line one\nLine two"}"""),
            Triple(GmailWriteIntent.REPLY, GmailWriteIntent.REPLY_SLUG,
                """{"recipient_email":"owner@example.test","thread_id":"thread_fixture","message_body":"Reply"}""")
        )
        for ((name, slug, args) in cases) {
            val call = GmailWriteIntent.map(NativeToolCall("fixture-id", name, args))!!
            assertEquals("fixture-id", call.id)
            assertEquals(ComposioExecutionTool.NAME, call.name)
            val mapped = JSONObject(call.arguments)
            assertEquals(slug, mapped.getString("tool_slug"))
            assertEquals(JSONObject(args).toString(), mapped.getJSONObject("arguments").toString())
        }
    }

    @Test fun malformedRecipientsMissingThreadAndUnapprovedExtraArgumentsNeverMap() {
        val send = JSONObject("""{"recipient_email":"owner@example.test","subject":"Subject","body":"Body"}""")
        for (args in listOf(JSONObject(send.toString()).put("recipient_email",
            "owner@example.test\nother@example.test"),
            JSONObject(send.toString()).put("subject", "Subject\nBcc: other@example.test"),
            JSONObject(send.toString()).put("body", " "), JSONObject(send.toString()).put("extra", true))) {
            assertNull(GmailWriteIntent.map(NativeToolCall("fixture", GmailWriteIntent.SEND, args.toString())))
        }
        assertNull(GmailWriteIntent.map(NativeToolCall("fixture", GmailWriteIntent.REPLY,
            """{"recipient_email":"owner@example.test","message_body":"Reply"}""")))
    }
}
