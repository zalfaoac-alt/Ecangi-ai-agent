package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockNativeToolTest {
    @Test fun definitionIsCorrect() = assertEquals("get_time", ClockNativeTool().definition.name)
    @Test fun returnsDatetime() = runBlocking {
        val out = JSONObject(ClockNativeTool().execute(JSONObject()))
        assertEquals("ok", out.getString("status"))
        assertTrue(out.has("datetime"))
    }
}
