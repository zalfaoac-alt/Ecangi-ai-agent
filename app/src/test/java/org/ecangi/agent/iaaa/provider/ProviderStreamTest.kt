package org.ecangi.agent.iaaa.provider

import okio.Buffer
import org.ecangi.agent.iaaa.ProviderFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderStreamTest {
    private fun events(vararg json: String) = Buffer().writeUtf8(json.joinToString("") { "data: $it\n\n" })

    @Test fun completeSseAssemblesArabicFrenchAndSplitToolArguments() {
        val s = ProviderStream.read(events(
            """{"choices":[{"index":0,"delta":{"content":"مرحبا "},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"content":"bonjour","tool_calls":[{"index":0,"id":"call1",""" +
                """"function":{"name":"read","arguments":"{\"x\":"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},""" +
                """"finish_reason":"tool_calls"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":4,"completion_tokens":8}}""",
            "[DONE]"))
        val turn = OpenAiCompatibleProvider.turn(s)
        assertEquals("مرحبا bonjour", turn.content)
        assertEquals("call1", turn.toolCalls.single().id)
        assertEquals("""{"x":1}""", turn.toolCalls.single().arguments)
        assertEquals(8,s.getJSONObject("usage").getInt("completion_tokens"))
    }

    @Test fun explicitStructuredMidStreamRefusalsAreTerminalForTopAndChoiceEnvelopes() {
        listOf(
            """{"error":{"code":403,"metadata":{"error_type":"content_policy_violation"}},"choices":""" +
                """[{"index":0,"finish_reason":"error","delta":{}}]}""",
            """{"choices":[{"index":0,"error":{"code":451},"finish_reason":"error","delta":{}}]}""",
            """{"error":{"code":"provider_error","metadata":{"error_type":"content_policy_violation"}}}""",
            """{"error":{"code":500},"choices":[{"index":0,"finish_reason":"content_filter"}]}""",
            """{"choices":[{"index":0,"finish_reason":"error","delta":{"refusal":"private text"}}]}"""
        ).forEach { event ->
            val failure=runCatching { ProviderStream.read(events(event,"[DONE]")) }.exceptionOrNull()
            assertTrue("Structured policy errors must stop",failure is CompatibleRefusal)
        }
    }

    @Test fun noPartialToolCallIsPublishedForTruncationOrFilter() {
        val partial = """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"send","arguments":"{"}}]},"finish_reason":null}]}"""
        assertTrue(runCatching { ProviderStream.read(events(partial)) }.isFailure)
        val filtered = runCatching { ProviderStream.read(events(partial,
            """{"choices":[{"index":0,"delta":{},"finish_reason":"content_filter"}]}""","[DONE]")) }.exceptionOrNull()
        assertTrue(filtered is ProviderFailure.Unavailable)
        val limited = ProviderStream.read(events(partial,
            """{"choices":[{"index":0,"delta":{},"finish_reason":"length"}]}""","[DONE]"))
        assertTrue(OpenAiCompatibleProvider.turn(limited).toolCalls.isEmpty())
    }

    private fun fails(vararg json: String) =
        assertTrue(runCatching { ProviderStream.read(events(*json, "[DONE]")) }.exceptionOrNull()
            is java.io.IOException)
    private val stop = """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
    private fun late(delta: String, reason: String = "null", index: Int = 0) =
        """{"choices":[{"index":$index,"delta":$delta,"finish_reason":$reason}]}"""

    @Test fun afterTheEndOnlyAnEmptyChunkIsAccepted() {
        val read = ProviderStream.read(events(stop, late("""{"role":"assistant","content":""}"""), "[DONE]"))
        assertEquals("stop", read.getJSONArray("choices").getJSONObject(0).getString("finish_reason"))
        fails(stop, late("""{"content":"more"}"""))
        fails(stop, late("{}", "\"length\""))
        fails(stop, late("{}", "\"stop\"", 1))
        fails(stop, late("""{"tool_calls":[{"index":0,"id":"c","function":{"name":"send","arguments":"{}"}}]}"""))
        val refused = runCatching { ProviderStream.read(events(stop, late("""{"refusal":"private"}"""), "[DONE]")) }
        assertTrue(refused.exceptionOrNull() is CompatibleRefusal)
    }

    private fun call(id: String, arguments: String = "{}", index: String = "", name: String = "read") =
        late("""{"tool_calls":[{$index"id":"$id","function":{"name":"$name","arguments":"$arguments"}}]}""")

    @Test fun callsWithoutANumberMustBeWholeAndDistinct() {
        val both = ProviderStream.read(events(call("a"), call("b"), stop, "[DONE]"))
        assertEquals(listOf("a", "b"), OpenAiCompatibleProvider.turn(both).toolCalls.map { it.id })
        fails(call("a"), call("a"), stop)
        fails(call(""), stop)
        fails(call("a", name = ""), stop)
        fails(call("a", arguments = "{"), stop)
        fails(call("a"), call("b", index = "\"index\":1,"), stop)
        fails(call("a", index = "\"index\":0,"), call("b"), stop)
        fails(late("""{"tool_calls":[{"id":"a"}]}"""), stop)
    }

    @Test fun malformedNumberedCallsCannotShareAnIdOrCoerceTheirIndex() {
        fails(call("same", index = "\"index\":0,"), call("same", index = "\"index\":1,"), stop)
        fails(call("a", index = "\"index\":0.5,"), stop)
        fails(call("a", index = "\"index\":\"0\","), stop)
    }

    @Test fun aCutOrUnfinishedCallNeverRunsWhateverTheEnding() {
        fails(call("a", arguments = "{", index = "\"index\":0,"), stop)
        val cut = ProviderStream.read(events(call("a"), late("{}", "\"length\""), "[DONE]"))
        assertTrue(OpenAiCompatibleProvider.turn(cut).toolCalls.isEmpty())
    }
}
