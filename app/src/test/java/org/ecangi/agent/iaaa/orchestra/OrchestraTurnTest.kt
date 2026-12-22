package org.ecangi.agent.iaaa.orchestra

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.pick
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestraTurnTest {
    private val seen = OrchestraFixtures.experience()
    private val turn = OrchestraTurn().apply {
        plan.remember(listOf("a"), listOf(listOf(pick(option("composio:A", "A")), pick(option("composio:B", "B")))))
    }
    private val call = NativeToolCall("1", "composio_execute", """{"tool_slug":"A"}""")
    private fun record(ok: Boolean, output: String) = ToolExecutionRecord("1", call.name, ok, output)

    @Test fun aSafeFailureIsCountedAndItsReceiptNamesTheReplacement() {
        val out = turn.observe(call, record(false,
            """{"error":{"code":"PROVIDER"},"effect_proof":"NOT_DISPATCHED"}"""), 5, seen).output
        assertEquals("1.2", JSONObject(out).getJSONObject("next_option").getString("ref"))
        assertEquals(1, seen.of("composio:A")!!.bad)
    }

    @Test fun aSuccessIsReturnedUntouched() {
        val record = record(true, """{"success":true}""")
        assertSame(record, turn.observe(call, record, 7, seen))
        assertEquals(7, seen.of("composio:A")!!.millis)
    }

    @Test fun theOwnersReadingTimeIsNotTheToolsSpeed() {
        turn.waitedForOwner()
        turn.observe(call, record(true, "{}"), 15_000, seen); assertEquals(0, seen.of("composio:A")!!.millis)
        turn.observe(call, record(true, "{}"), 300, seen); assertEquals(300, seen.of("composio:A")!!.millis)
    }

    @Test fun withoutTheModuleNothingIsLearnedOrChanged() = runBlocking {
        val record = record(false, """{"error":{"code":"PROVIDER"},"effect_proof":"NOT_DISPATCHED"}""")
        OrchestraModule(OrchestraFixtures.Ports(), seen).stop()
        assertSame(record, OrchestraTurn.after(call, record, 0))
        assertTrue(seen.of("composio:A") == null)
    }
}
