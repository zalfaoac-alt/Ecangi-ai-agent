package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WrittenCallsTest {
    private val tools = JSONArray("""[{"type":"function","function":{"name":"web_search","parameters":{"type":"object","properties":{
        "query":{"type":"string"},"count":{"type":"integer"},"sites":{"type":"array"}}}}}]""")
    private fun read(text: String, offered: JSONArray = tools) = WrittenCalls.read(ModelTurn(text), offered)

    /** As the free model really wrote it on 2 Jan 2027. */
    @Test fun aCallWrittenAsTextBecomesTheCall() {
        val turn = read("سأبحث الآن.\n\n<tool_call>\n<function=web_search>\n<parameter=query>\nفرص عمل عن بعد لبنان " +
            "2027\n</parameter>\n" +
            "<parameter=count>\n5\n</parameter>\n<parameter=sites>\n[\"a.com\"]\n</parameter>\n</function>\n</tool_call>")
        assertEquals("سأبحث الآن.", turn.content)
        val arguments = JSONObject(turn.toolCalls.single().arguments)
        assertEquals("web_search", turn.toolCalls.single().name)
        assertEquals("فرص عمل عن بعد لبنان 2027", arguments.getString("query"))
        assertEquals(5, arguments.get("count"))
        assertEquals("a.com", arguments.getJSONArray("sites").getString(0))
    }

    @Test fun theOtherFormAndSeveralAtOnceAreReadAndEachGetsItsOwnId() {
        val one = """<tool_call>{"name":"web_search","arguments":{"query":"a"}}</tool_call>"""
        val turn = read("$one\n${one.replace("\"a\"", "\"b\"").removeSuffix("</tool_call>")}")
        assertEquals(null, turn.content)
        assertEquals(listOf("a", "b"), turn.toolCalls.map { JSONObject(it.arguments).getString("query") })
        assertEquals(2, ProviderTurn.distinct(turn, JSONArray()).toolCalls.map { it.id }.filter { it.isNotBlank() }
            .toSet().size)
    }

    @Test fun anExampleAStrangeToolAndBrokenMarksStayText() {
        val call = """<tool_call>{"name":"web_search","arguments":{"query":"a"}}</tool_call>"""
        listOf("Write $call to search.", "```\n$call", call.replace("web_search", "send_mail"),
            "<tool_call>not a call</tool_call>",
            """<tool_call>{"name":"web_search"}</tool_call>""", "no marks at all").forEach {
            val turn = ModelTurn(it)
            assertSame(it, turn, WrittenCalls.read(turn, tools))
        }
        val real = ModelTurn(call, listOf(NativeToolCall("1", "web_search", "{}")))
        assertSame(real, WrittenCalls.read(real, tools))
    }

    @Test fun whenNothingMayBeCalledOnlyTheMarksGo() {
        val turn = read("The answer is 4.\n<tool_call>{\"name\":\"web_search\",\"arguments\":{}}</tool_call>",
            JSONArray())
        assertEquals("The answer is 4.", turn.content)
        assertEquals(emptyList<NativeToolCall>(), turn.toolCalls)
    }
}
