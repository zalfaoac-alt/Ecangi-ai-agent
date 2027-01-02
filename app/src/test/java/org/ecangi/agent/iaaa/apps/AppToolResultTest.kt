package org.ecangi.agent.iaaa.apps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppToolResultTest {
    @Test fun successShape() {
        val result = JSONObject(AppToolResult.ok(JSONObject().put("id", 1)))
        assertTrue(result.getBoolean("ok"))
        assertEquals(1, result.getJSONObject("data").getInt("id"))
        assertFalse(result.has("error"))
    }
    @Test fun everyErrorCode() {
        for (code in AppToolResult.Code.values()) {
            val result = JSONObject(AppToolResult.error(code, "Test message"))
            assertFalse(result.getBoolean("ok"))
            assertEquals(code.name, result.getJSONObject("error").getString("code"))
            assertEquals("Test message", result.getJSONObject("error").getString("message"))
            assertFalse(result.has("data"))
        }
    }
}
