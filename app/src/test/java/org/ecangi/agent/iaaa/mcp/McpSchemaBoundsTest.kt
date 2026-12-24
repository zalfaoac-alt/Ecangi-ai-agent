package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class McpSchemaBoundsTest {
    private fun check(schema: String, arguments: String): String? =
        McpSchema.violation(McpSchema.bounded(JSONObject(schema)), JSONObject(arguments))

    private val limits = """{"type":"object","properties":{
        "name":{"type":"string","minLength":2,"maxLength":4},
        "size":{"type":"number","minimum":1,"maximum":10},
        "tags":{"type":"array","minItems":1,"maxItems":2,"items":{"type":"string"}}}}"""

    @Test fun textAndNumbersStayInsideTheirDeclaredLimits() {
        assertNull(check(limits, """{"name":"abc","size":5,"tags":["a"]}"""))
        assertEquals("arguments.name:maxLength", check(limits, """{"name":"abcde"}"""))
        assertEquals("arguments.name:minLength", check(limits, """{"name":"a"}"""))
        assertEquals("arguments.size:maximum", check(limits, """{"size":11}"""))
        assertEquals("arguments.size:minimum", check(limits, """{"size":0}"""))
    }

    @Test fun listsKeepTheirSizeAndEveryItemIsChecked() {
        assertEquals("arguments.tags:maxItems", check(limits, """{"tags":["a","b","c"]}"""))
        assertEquals("arguments.tags:minItems", check(limits, """{"tags":[]}"""))
        assertEquals("arguments.tags[1]:type", check(limits, """{"tags":["a",2]}"""))
    }

    @Test fun constAndEnumRejectOtherValues() {
        val schema = """{"type":"object","properties":{"mode":{"enum":["a","b"]},"kind":{"const":"x"}}}"""
        assertNull(check(schema, """{"mode":"a","kind":"x"}"""))
        assertEquals("arguments.mode:enum", check(schema, """{"mode":"c"}"""))
        assertEquals("arguments.kind:const", check(schema, """{"kind":"y"}"""))
    }

    @Test fun everyDeclaredTypeIsEnforced() {
        val cases = mapOf("string" to "1", "boolean" to "\"x\"", "integer" to "1.5", "number" to "\"n\"",
            "null" to "1", "array" to "{}", "object" to "[]")
        cases.forEach { (type, bad) ->
            val schema = """{"type":"object","properties":{"v":{"type":"$type"}}}"""
            assertEquals(type, "arguments.v:type", check(schema, """{"v":$bad}"""))
        }
        assertNull(check("""{"type":"object","properties":{"v":{"type":"integer"}}}""", """{"v":3}"""))
        assertEquals("arguments.v:type",
            check("""{"type":"object","properties":{"v":{"type":"mystery"}}}""", """{"v":3}"""))
    }
}
