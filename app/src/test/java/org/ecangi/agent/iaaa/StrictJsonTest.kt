package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StrictJsonTest {
    @Test fun standardNestedDataIsAcceptedWithoutRewritingIt() {
        val raw = """{"key":{"n":-2.5e+3,"list":[true,false,null,"a\n\u0041"]},"other":{"n":0}}"""
        val result = StrictJson.objectOrNull(raw)!!
        assertEquals(-2500.0, result.getJSONObject("key").getDouble("n"), 0.0)
        assertEquals("a\nA", result.getJSONObject("key").getJSONArray("list").getString(3))
        assertNotNull(StrictJson.objectOrNull("{} \r\n"))
    }

    @Test fun rejectsAmbiguousOrNonstandardSyntaxAtAnyDepth() {
        val invalid = listOf(
            """{"x":{"a":1,"\u0061":2}}""", """{"x":[{"a":1,"a":2}]}""",
            """{"x":01}""", """{"x":1.}""", """{"x":1e}""", """{"x":+1}""",
            """{"x":"\q"}""", """{"x":null,}""", """{"x":[1,]}""", """{'x':1}""",
            """{"x":true}{}""", """{"x":true/*comment*/}""", "{\"x\":\"bad\nline\"}"
        )
        invalid.forEach { assertNull(it, StrictJson.objectOrNull(it)) }
    }
}
