package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class McpSchemaTest {
    private val schema = JSONObject("""{"type":"object","required":["q"],"additionalProperties":false,
        "properties":{"q":{"type":"string","maxLength":5},"n":{"type":"integer","minimum":1}}}""")
    private val text = McpSchema.bounded(schema)!!

    @Test fun aValidInputPasses() = assertNull(McpSchema.violation(text, JSONObject("""{"q":"abc","n":2}""")))

    @Test fun missingWrongTypeExtraAndOutOfRangeInputsAreRefused() {
        assertEquals("arguments.q:required", McpSchema.violation(text, JSONObject("{}")))
        assertEquals("arguments.q:type", McpSchema.violation(text, JSONObject("""{"q":1}""")))
        assertEquals("arguments.x:unexpected", McpSchema.violation(text, JSONObject("""{"q":"a","x":1}""")))
        assertEquals("arguments.q:maxLength", McpSchema.violation(text, JSONObject("""{"q":"abcdefg"}""")))
        assertEquals("arguments.n:minimum", McpSchema.violation(text, JSONObject("""{"q":"a","n":0}""")))
    }

    @Test fun aSchemaItCannotUnderstandIsNeverGuessed() {
        assertNull(McpSchema.bounded(JSONObject("""{"type":"object","oneOf":[{"type":"string"}]}""")))
        assertNull(McpSchema.bounded(JSONObject("""{"type":"object","properties":{"a":{"${'$'}ref":"http://x/y"}}}""")))
        assertEquals("SCHEMA_UNAVAILABLE", McpSchema.violation(null, JSONObject()))
        assertNotNull(text)
    }

    @Test fun anOversizeOrTooDeepSchemaIsNotCheckable() {
        var deep = JSONObject().put("type", "string")
        repeat(McpSchema.MAX_DEPTH + 2) { deep = JSONObject().put("type", "object").put("properties",
            JSONObject().put("a", deep)) }
        assertNull(McpSchema.bounded(deep))
        val big = JSONObject().put("type", "object").put("description", "x".repeat(McpSchema.MAX_CHARS + 1))
        assertNull(McpSchema.bounded(big))
    }
}
