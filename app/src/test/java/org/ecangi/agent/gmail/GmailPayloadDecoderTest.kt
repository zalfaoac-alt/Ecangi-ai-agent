package org.ecangi.agent.gmail

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class GmailPayloadDecoderTest {
    private fun encoded(text: String) =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(text.toByteArray(Charsets.UTF_8))

    @Test fun extractsPlainTextFromMultipart() {
        val payload = JSONObject().put("mimeType", "multipart/alternative")
            .put("parts", JSONArray().put(JSONObject()
                .put("mimeType", "text/plain")
                .put("body", JSONObject().put("data", encoded("Hello, owner.")))))
        assertEquals("Hello, owner.", GmailPayloadDecoder.extract(payload))
    }

    @Test fun htmlFallbackRemovesScriptMarkup() {
        val payload = JSONObject().put("mimeType", "text/html")
            .put("body", JSONObject().put("data", encoded(
                "<p>Useful &amp; true</p><script>alert(1)</script>")))
        assertEquals("Useful & true", GmailPayloadDecoder.extract(payload))
    }

    @Test fun malformedBase64IsNotExecuted() {
        assertEquals("", GmailPayloadDecoder.extract(JSONObject()
            .put("mimeType", "text/plain")
            .put("body", JSONObject().put("data", "***not-base64***"))))
    }
}
