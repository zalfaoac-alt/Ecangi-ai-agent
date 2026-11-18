package org.ecangi.agent.local

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalToolResponseTest {
    private val definitions = JSONArray().put(
        JSONObject().put("function", JSONObject().put("name", "web_search")))

    @Test fun acceptsOnlyRegisteredJsonCalls() {
        val raw = """{"content":"","tool_calls":[{"name":"web_search","arguments":{"query":"public climate data"}}]}"""
        val answer = LocalToolResponse.decode(raw, definitions)
        assertEquals(1, answer.toolCalls.size)
        assertEquals("web_search", answer.toolCalls[0].name)
        assertEquals("public climate data", JSONObject(answer.toolCalls[0].arguments).getString("query"))
    }

    @Test fun rejectsUnknownToolNames() {
        val raw = """{"content":"unsupported","tool_calls":[{"name":"execute_shell","arguments":{"command":"whoami"}}]}"""
        val answer = LocalToolResponse.decode(raw, definitions)
        assertEquals("unsupported", answer.content)
        assertTrue(answer.toolCalls.isEmpty())
    }

    @Test fun acceptsPlainTextWhenLightweightModelCannotFollowJson() {
        val answer = LocalToolResponse.decode("A useful offline answer.", definitions)
        assertEquals("A useful offline answer.", answer.content)
        assertTrue(answer.toolCalls.isEmpty())
    }
}
