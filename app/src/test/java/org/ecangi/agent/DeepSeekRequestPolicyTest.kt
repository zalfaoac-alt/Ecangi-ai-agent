package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeepSeekRequestPolicyTest {
    @Test fun jsonInstructionIsPresentWithoutRemovingConversation() {
        val original = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "Respect approval gates"))
            .put(JSONObject().put("role", "user").put("content", "مرحبا"))
        val messages = DeepSeekRequestPolicy.jsonMessages(original)
        assertEquals(3, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("JSON"))
        assertEquals("Respect approval gates", messages.getJSONObject(1).getString("content"))
        assertEquals("مرحبا", messages.getJSONObject(2).getString("content"))
        assertEquals(2, original.length())
    }
}
