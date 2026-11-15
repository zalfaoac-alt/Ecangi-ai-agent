package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class StabilizationTest {
    @Test fun plainTextIsInertFinal() {
        val result = JSONObject(ResponseNormalizer.normalize("Hello!"))
        assertEquals("final", result.getString("type"))
        assertEquals("Hello!", result.getString("answer"))
    }
    @Test fun markdownJsonIsParsed() {
        val raw = "```json\n{\"type\":\"final\",\"answer\":\"OK\"}\n```"
        assertEquals("OK", JSONObject(ResponseNormalizer.normalize(raw)).getString("answer"))
    }
    @Test fun malformedToolCannotExecute() {
        assertEquals("final", JSONObject(ResponseNormalizer.normalize("call send_sms now")).getString("type"))
    }
    @Test fun validToolContractIsPreserved() {
        assertEquals("tool", JSONObject(ResponseNormalizer.normalize("{\"type\":\"tool\",\"tool\":\"clock\",\"arguments\":{}}")).getString("type"))
    }
    @Test fun fastPathIsConservative() {
        assertTrue(FastPathPolicy.eligible("hello", null, emptySet()))
        assertTrue(FastPathPolicy.eligible("اشرح الفرق بين الحقيقة والافتراض", null, emptySet()))
        assertFalse(FastPathPolicy.eligible("send SMS", null, emptySet()))
        assertFalse(FastPathPolicy.eligible("hello", "task-1", emptySet()))
    }
}
