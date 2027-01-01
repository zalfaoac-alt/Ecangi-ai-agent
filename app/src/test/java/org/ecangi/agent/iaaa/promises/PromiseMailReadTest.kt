package org.ecangi.agent.iaaa.promises

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseMailReadTest {
    @Test fun ownerInitiatedProjectionKeepsTrueSenderNotReplyToAndRejectsAmbiguousRecipient() {
        val raw = JSONObject().put("from", "Maya <maya@example.test>")
            .put("to", "Dana <dana@example.test>, Sami <sami@example.test>")
        val info = PromiseMailRead.identities(raw) { name ->
            if (name == "Reply-To") "other@example.test" else null
        }
        assertEquals("maya@example.test", info.getJSONObject("from").getString("address"))
        assertFalse(info.has("to"))
    }

    @Test fun copyToSameMailboxCannotBecomeAPromiseToSomeoneElse() {
        val self = JSONObject().put("from", "Maya <maya@example.test>").put("to", "Other label <maya@EXAMPLE.TEST>")
        val outcome = PromiseMailRead.identities(self) { null }
        assertTrue(outcome.optBoolean("self_mail"))
        val other = JSONObject().put("from", "maya@example.test").put("to", "dana@example.test")
        assertFalse(PromiseMailRead.identities(other) { null }.optBoolean("self_mail"))
    }

    @Test fun bulkAndAutomaticHeadersAreNotHumanCommitments() {
        val info = PromiseMailRead.identities(JSONObject()) { name ->
            if (name == "Auto-Submitted") "auto-generated" else null
        }
        assertTrue(info.getBoolean("automated"))
    }
    @Test fun onlyTheLocalOptInProjectionAddsVerifiedMailboxMetadata() {
        val raw = JSONObject().put("id", "thread_123").put("messages", org.json.JSONArray().put(
            JSONObject().put("id", "message_123").put("from", "Maya <maya@example.test>")
                .put("to", "Dana <dana@example.test>").put("messageText", "I will send the draft.")
        ))
        val normal = org.ecangi.agent.iaaa.composio.GmailReadSummary.compactThread(raw)
        val opted = org.ecangi.agent.iaaa.composio.GmailReadSummary.compactThread(raw, promiseRead = true)
        assertFalse(normal.getJSONArray("messages").getJSONObject(0).has("promise_identity"))
        val peer = opted.getJSONArray("messages").getJSONObject(0).getJSONObject("promise_identity")
        assertEquals("dana@example.test", peer.getJSONObject("to").getString("address"))
    }
    @Test fun optedSourcePreservesAuthoredCharactersAndUsesServerTimestampNotHeader() {
        val body = "I will send the draft.\n\nOriginal \u200f boundary."
        val raw = JSONObject().put("messageText", body).put("internalDate", "0")
        val out = JSONObject()
        PromiseMailRead.project(out, raw) { "Fri, 18 Dec 2026 10:00:00 GMT" }
        assertEquals(body, out.getString("untrusted_body"))
        assertEquals("1970-01-01T00:00:00Z", out.getString("promise_message_time"))
        PromiseMailRead.project(out, raw.removeTime(), { "Fri, 18 Dec 2026 10:00:00 GMT" })
        assertFalse(out.has("promise_message_time"))
    }

    @Test fun mixedScriptCodesAreMaskedBeforeProjectionWithoutAlteringOtherDigits() {
        val body = "Verification code: ١2٣4.\n\nJe livrerai ٣ boîtes demain."
        val raw = JSONObject().put("messageText", body)
        val out = JSONObject()
        PromiseMailRead.project(out, raw) { null }
        assertEquals(
            "Verification code: [code hidden].\n\nJe livrerai ٣ boîtes demain.",
            out.getString("untrusted_body")
        )
    }

    @Test fun oversizedSourceProjectsNoBodyThatCouldClipAMaskingMatch() {
        val body = "a".repeat(5_980) + " Verification code: 123456"
        val out = JSONObject()
        PromiseMailRead.project(out, JSONObject().put("messageText", body)) { null }
        assertTrue(out.getBoolean("body_truncated"))
        assertFalse(out.has("untrusted_body"))
    }

    @Test fun singleQuotedDisplayNameWithCommaIsNotMistakenForSeveralRecipients() {
        val metadata = PromiseMailRead.identities(JSONObject()
            .put("to", """"Reader, Maya" <maya@example.test>""")) { null }
        val party = metadata.getJSONObject("to")
        assertEquals("Reader, Maya", party.getString("name"))
        assertEquals("maya@example.test", party.getString("address"))
    }

    @Test fun ambiguousAndMalformedMailboxesAreNeverAttributedToOneRecipient() {
        val values = listOf(
            """"Reader, Maya" <maya@example.test>, Sam <sam@example.test>""",
            """"Reader <maya@example.test>""",
            "Group: <maya@example.test>",
            "\nmaya@example.test",
            ".maya@example.test",
            "maya@-host.example"
        )
        values.forEach { value ->
            assertFalse(value, PromiseMailRead.identities(JSONObject().put("to", value)) { null }.has("to"))
        }
    }

    @Test fun duplicateStructuredAuthorDisablesAttributionWithoutFallingBackToProviderSender() {
        val headers = org.json.JSONArray()
            .put(header("From", "Maya <maya@example.test>"))
            .put(header("fRoM", "Sami <sami@example.test>"))
            .put(header("To", "Dana <dana@example.test>"))
        val identity = projectStructured(headers)
        assertFalse(identity.has("from"))
        assertFalse(identity.has("to"))
    }

    @Test fun duplicateStructuredRecipientCannotPickFirstOrFallbackButKeepsUnambiguousAuthor() {
        val headers = org.json.JSONArray()
            .put(header("From", "Maya <maya@example.test>"))
            .put(header("To", "Dana <dana@example.test>"))
            .put(header("to", "Sami <sami@example.test>"))
        val identity = projectStructured(headers)
        assertEquals("maya@example.test", identity.getJSONObject("from").getString("address"))
        assertFalse(identity.has("to"))
    }

    @Test fun malformedStructuredAuthorDoesNotFallBackToLowerFidelitySender() {
        val headers = org.json.JSONArray().put(header("From", JSONObject().put("value", "ignored")))
            .put(header("To", "Dana <dana@example.test>"))
        val identity = projectStructured(headers)
        assertFalse(identity.has("from"))
        assertFalse(identity.has("to"))
    }

    private fun projectStructured(headers: org.json.JSONArray): JSONObject {
        val message = JSONObject().put("id", "message_123")
            .put("sender", "Fallback <fallback@example.test>").put("to", "Fallback <fallback@example.test>")
            .put("messageText", "I will send the file.").put("payload", JSONObject().put("headers", headers))
        val thread = JSONObject().put("id", "thread_123").put("messages", org.json.JSONArray().put(message))
        val result = org.ecangi.agent.iaaa.composio.GmailReadSummary.compactThread(thread, promiseRead = true)
        return result.getJSONArray("messages").getJSONObject(0).getJSONObject("promise_identity")
    }

    private fun header(name: String, value: Any) = JSONObject().put("name", name).put("value", value)

    private fun JSONObject.removeTime(): JSONObject = apply { remove("internalDate") }
}
