package org.ecangi.agent.iaaa.provider

import okio.Buffer
import org.ecangi.agent.iaaa.ProviderFailure
import org.junit.Assert.*
import org.junit.Test

class ProviderStreamTest {
    private fun events(vararg json: String) = Buffer().writeUtf8(json.joinToString("") { "data: $it\n\n" })

    @Test fun completeSseAssemblesArabicFrenchAndSplitToolArguments() {
        val s = ProviderStream.read(events(
            """{"choices":[{"index":0,"delta":{"content":"مرحبا "},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"content":"bonjour","tool_calls":[{"index":0,"id":"call1","function":{"name":"read","arguments":"{\"x\":"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},"finish_reason":"tool_calls"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":4,"completion_tokens":8}}""",
            "[DONE]"))
        val turn = OpenAiCompatibleProvider.turn(s)
        assertEquals("مرحبا bonjour", turn.content)
        assertEquals("call1", turn.toolCalls.single().id)
        assertEquals("""{"x":1}""", turn.toolCalls.single().arguments)
        assertEquals(8,s.getJSONObject("usage").getInt("completion_tokens"))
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
}
