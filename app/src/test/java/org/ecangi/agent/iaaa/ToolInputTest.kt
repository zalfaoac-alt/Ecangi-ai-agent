package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ToolInputTest {
    private val schema = JSONObject("""{"type":"object","properties":{"to":{"type":"string"},"n":{"type":"integer"},
        "rows":{"type":"array"},"more":{"type":"object"}},"required":["to"]}""")
    private fun refusal(text: String) = ToolInput.read(text, schema).refusal

    @Test fun `what is not an object is refused`() {
        listOf("", "[]", "null", "\"x\"", "{", "text").forEach { assertEquals("INVALID_ARGUMENT_JSON", refusal(it)) }
    }

    @Test fun `a missing part is named from the contract, never from the model's words`() {
        assertEquals("INVALID_ARGUMENT: \"to\" is required", refusal("""{"n":1,"evil name":"x"}"""))
        assertEquals("INVALID_ARGUMENT: \"to\" is required", refusal("""{"to":null}"""))
    }

    @Test fun `a list or an object where plain text belongs is refused, and the reverse`() {
        assertEquals("INVALID_ARGUMENT: \"to\" must be a single string", refusal("""{"to":["a","b"]}"""))
        assertEquals("INVALID_ARGUMENT: \"n\" must be a single integer", refusal("""{"to":"a","n":{"x":1}}"""))
        assertEquals("INVALID_ARGUMENT: \"rows\" must be a list", refusal("""{"to":"a","rows":"b"}"""))
        assertEquals("INVALID_ARGUMENT: \"more\" must be an object", refusal("""{"to":"a","more":[1]}"""))
    }

    @Test fun `a number written as text stays the tool's own decision`() {
        val read = ToolInput.read("""{"to":"a","n":"5","extra":true}""", schema)
        assertEquals("a", read.arguments?.getString("to"))
        assertEquals("", read.refusal)
        assertNotNull(ToolInput.read("{}", JSONObject()).arguments)
        assertNull(ToolInput.violation(JSONObject(), JSONObject()))
    }
}
