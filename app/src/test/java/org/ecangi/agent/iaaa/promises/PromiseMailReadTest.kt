package org.ecangi.agent.iaaa.promises

import org.json.JSONObject
import org.junit.Assert.*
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
}
