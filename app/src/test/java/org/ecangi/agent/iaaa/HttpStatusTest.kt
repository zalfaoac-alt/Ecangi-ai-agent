package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpStatusTest {
    @Test fun statusRangesPreserveProtocolBoundariesWithoutCoercion() {
        for (code in 0..650) {
            assertEquals(code in 200..299, HttpStatus.optionalSuccess(code))
            assertEquals(code in 200..299, HttpStatus.optionalSuccess(code.toLong()))
            assertEquals(code in 500..599, code in HttpStatus.serverErrors)
            assertEquals(code in 100..599, code in HttpStatus.valid)
        }
        assertTrue(HttpStatus.optionalSuccess(null))
        for (value in listOf("200", 200.0, JSONObject.NULL, Long.MAX_VALUE)) {
            assertFalse(HttpStatus.optionalSuccess(value))
        }
    }
}
