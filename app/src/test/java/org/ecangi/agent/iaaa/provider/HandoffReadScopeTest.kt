package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffReadScopeTest {
    private val proposal = JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(
        JSONObject().put("id", "past").put("function", JSONObject().put("name", "recall").put("arguments",
            """{"x":1}"""))))
    private val result = JSONObject().put("role", "tool").put("tool_call_id", "past").put("content", "receipt")
    private val definitions = JSONArray().put(JSONObject().put("function", JSONObject().put("name", "recall")))
        .put(JSONObject().put("function", JSONObject().put("name", "send")))
    @Test fun unmatchedOrAlteredHistoryCannotCarryToolAuthority() {
        val history = JSONArray().put(proposal).put(result)
        val scope = HandoffReadScope(history.toString(), setOf("recall"), setOf("past"))
        assertTrue(scope.valid(history))
        val partial = JSONArray().put(proposal)
        assertFalse(HandoffReadScope(partial.toString(), setOf("recall"), setOf("past")).valid(partial))
        assertFalse(HandoffReadScope(history.toString(), setOf("recall"), setOf("wrong")).valid(history))
        history.put(JSONObject().put("role", "user").put("content", "new boundary"))
        assertFalse(scope.valid(history))
        assertEquals(0, scope.tools(history, definitions).length())
    }
    @Test fun readAuthorityCannotAuthorizeAdditionalEffectOrDuplicateIdentity() {
        val history = JSONArray().put(proposal).put(result)
        val scope = HandoffReadScope(history.toString(), setOf("recall"), setOf("past"))
        val offered = scope.tools(history, definitions)
        assertEquals(1, offered.length())
        assertTrue(scope.accepts(history, offered, listOf(NativeToolCall("new", "recall", """{"x":2}"""))))
        assertFalse(scope.accepts(history, offered, listOf(NativeToolCall("new", "send", "{}"))))
        assertFalse(scope.accepts(history, offered, listOf(NativeToolCall("past", "recall", """{"x":2}"""))))
        assertFalse(scope.accepts(history, offered, listOf(NativeToolCall("new", "recall", """{"x":1.0}"""))))
        assertFalse(scope.accepts(history, offered, listOf(NativeToolCall("new", "recall", """{"x":2} trailing"""))))
    }
}
