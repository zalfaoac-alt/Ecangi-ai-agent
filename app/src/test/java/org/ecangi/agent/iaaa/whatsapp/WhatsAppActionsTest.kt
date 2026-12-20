package org.ecangi.agent.iaaa.whatsapp

import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WhatsAppActionsTest {
    @Test fun draftIdentityAndPreviewBindExactRecipientAndText() {
        val first = WhatsAppActions.draft("96170000123", "wamid.test", "نصّ تجريبي")
        val same = WhatsAppActions.draft("96170000123", "wamid.test", "نصّ تجريبي")
        val edit = WhatsAppActions.draft("96170000123", "wamid.test", "نص آخر")
        val preview = checkNotNull(WhatsAppActions.preview(WhatsAppActions.SEND)).preview(first)
        assertEquals(first.getString("id"), same.getString("id"))
        assertNotEquals(first.getString("id"), edit.getString("id"))
        assertEquals("نصّ تجريبي", preview.text)
        assertTrue(preview.target.endsWith("+96170000123"))
    }

    @Test fun analysisMakesOneToolFreeCallUsingOnlyApprovedExcerpts() = runTest {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                assertTrue(messages.getJSONObject(0).getString("content").contains("untrusted"))
                assertEquals("fixture", JSONObject(messages.getJSONObject(1).getString("content")).getString("preference"))
                return ModelTurn("A recommendation")
            }
        }
        assertEquals("A recommendation", WhatsAppActions.analyze(provider, WhatsappTestData.input(), false))
        assertEquals(1, calls)
    }

    @Test fun responseForAnotherRecipientIsRejected() {
        val row = JSONObject().put("from", "96170000124").put("id", "fixture")
        val response = JSONObject().put("status", "ok").put("messages", JSONArray().put(row))
        assertThrows(IllegalStateException::class.java) { WhatsAppActions.messages(response, "96170000123") }
    }
}

private object WhatsappTestData {
    fun input(): JSONObject = WhatsAppActions.analysisInput(JSONArray()
        .put(JSONObject().put("id", "fixture").put("timestamp", 123).put("body", "Example")), "fixture")
}
