package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LiveToolPumpQueueTest {
    private fun call(id: String) = FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(id)), id)

    @Test fun aFullQueueRejectsTheBatchAndReleasesBusy() {
        val states = mutableListOf<Boolean>()
        val pump = LiveToolPump(
            { c -> FunctionResponsePart(c.name, JsonObject(emptyMap()), c.id) },
            { },
            { states += it }
        )
        repeat(8) { pump.submit(listOf(call("c$it"))) }
        try {
            pump.submit(listOf(call("overflow")))
            fail("a ninth queued batch must be rejected")
        } catch (e: IllegalStateException) {
            assertEquals("LIVE_TOOL_QUEUE_FULL", e.message)
        }
        assertTrue(pump.busy)
        assertEquals(listOf(true), states)
    }

    @Test fun anEmptyBatchIsIgnored() {
        val pump = LiveToolPump({ c -> FunctionResponsePart(c.name, JsonObject(emptyMap()), c.id) }, { })
        pump.submit(emptyList())
        assertFalse(pump.busy)
    }
}
