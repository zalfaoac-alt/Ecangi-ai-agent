package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTransportRetry
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class TraceRuntimeTest {
    @Test fun providerAttemptsCountEvenWhenFirstFailsAndDefinitionsAreNotToolCalls() = runBlocking {
        var attempts = 0
        var nanos = 0L
        val source = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (++attempts == 1) throw SocketTimeoutException("secret fixture must never be retained")
                return ModelTurn("mail body fixture", listOf(NativeToolCall("outside-id", "get_time", "{}")))
            }
        }
        val trace = TurnTrace("1.2.3", "abc1234", 100_000)
        val runtime = TraceRuntime(trace) { nanos.also { nanos += 4_000_000 } }
        val answer = withContext(runtime) {
            ModelTransportRetry.complete(runtime.wrap(source), JSONArray(), JSONArray().put("offered").put("unused"),
                "auto", networkDelays = listOf(0))
        }
        assertEquals(1, answer.toolCalls.size)
        val row = trace.finish("chat", false, "en", null, 10)
        val spans = row.getJSONArray("spans")
        assertEquals(2, spans.length())
        assertEquals(1, row.getInt("retry.count"))
        assertEquals("TIMEOUT", spans.getJSONObject(0).getString("error.type"))
        assertEquals(4, spans.getJSONObject(0).getInt("duration.ms"))
        assertEquals(2, spans.getJSONObject(1).getInt("tools.exposed"))
        assertEquals(1, spans.getJSONObject(1).getInt("tool_calls.requested"))
        for (forbidden in listOf("secret fixture", "mail body", "outside-id", "offered", "unused"))
            assertFalse(row.toString().contains(forbidden))
    }
    @Test fun refusalsAndDispatchedAttemptsAreDistinctAndArgumentsStayContentFree() = runBlocking {
        val trace = TurnTrace("1.2.3", "abc1234", 100_000)
        val run = TraceRuntime(trace)
        val call = NativeToolCall("provider id", "save_to_file", """{"name":"private name","content":"private text"}""")
        val schema = org.json.JSONObject("""{"properties":{"name":{},"content":{}}}""")
        withContext(run) {
            TraceRuntime.dispatch(call, schema) {
                org.ecangi.agent.iaaa.ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
            }
            TraceRuntime.dispatch(call, schema) { started ->
                started()
                org.ecangi.agent.iaaa.ToolExecutionRecord(call.id, call.name, true, """{"success":true}""")
            }
        }
        val spans = trace.finish("chat", false, "en", null, 10).getJSONArray("spans")
        assertFalse(spans.getJSONObject(0).getBoolean("dispatched"))
        assertEquals("FORBIDDEN", spans.getJSONObject(0).getString("error.type"))
        assertTrue(spans.getJSONObject(1).getBoolean("dispatched"))
        assertEquals(2, spans.getJSONObject(1).getJSONArray("argument.keys").length())
        assertFalse(spans.toString().contains("private"))
    }
}
