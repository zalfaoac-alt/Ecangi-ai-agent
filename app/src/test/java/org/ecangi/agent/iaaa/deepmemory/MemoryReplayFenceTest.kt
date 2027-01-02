package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryReplayFenceTest {
    private val secret = "synthetic private memory content"
    private fun toolCall(id: String, name: String, args: String) = JSONObject().put("id", id)
        .put("type", "function").put("function", JSONObject().put("name", name).put("arguments", args))
    private fun assistant(call: JSONObject) = JSONObject().put("role", "assistant").put("content", JSONObject.NULL)
        .put("tool_calls", JSONArray().put(call))
    private fun receipt(id: String, output: String) = JSONObject().put("role", "tool").put("tool_call_id", id)
        .put("content", output)
    private fun transcript(): JSONArray = JSONArray().put(JSONObject().put("role", "user").put("content",
        "Owner question"))
        .put(assistant(toolCall("recall", "recall", """{"key":"fixture"}""")))
        .put(receipt("recall", secret))
        .put(assistant(toolCall(secret, "get_time", secret)).put("content", secret).put("reasoning_content", secret))
        .put(receipt(secret, secret))

    @Test fun revocationProjectsDerivedContentIdsAndArgumentsWithoutMutatingLocalTranscript() {
        var on = true
        val fence = MemoryReplayFence(MemorySwitch.Permit { on })
        val original = transcript()
        fence.observe(ToolExecutionRecord("recall", "recall", true, secret))
        fence.observe(ToolExecutionRecord(secret, "get_time", true, """{"status":"ok","datetime":"12:00"}"""))
        assertSame(original, fence.project(original))
        on = false
        val projected = fence.project(original)
        assertFalse(projected.toString().contains(secret))
        assertTrue(projected.toString().contains("Owner question"))
        assertTrue(projected.toString().contains("12:00"))
        assertTrue(original.toString().contains(secret))
        val aliasedCall = projected.getJSONObject(3).getJSONArray("tool_calls").getJSONObject(0).getString("id")
        assertEquals(aliasedCall, projected.getJSONObject(4).getString("tool_call_id"))
        assertFalse(fence.project(projected).toString().contains(secret))
        assertTrue(fence.project(projected).toString().contains("12:00"))
    }

    @Test fun detachedModelRequestAfterRevocationFailsClosed() {
        var on = true
        val fence = MemoryReplayFence(MemorySwitch.Permit { on })
        fence.observe(ToolExecutionRecord("recall", "recall", true, secret))
        on = false
        val detached = JSONArray().put(JSONObject().put("role", "user").put("content", secret))
        assertThrows(ProviderFailure.Unavailable::class.java) { fence.project(detached) }
    }

    @Test fun noNativeMemoryReceiptLeavesOrdinaryConversationUntouched() {
        val fence = MemoryReplayFence(MemorySwitch.Permit { false })
        val plain = JSONArray().put(JSONObject().put("role", "user").put("content", "Ordinary owner input"))
        assertSame(plain, fence.project(plain))
    }
    @Test fun initialContextRevocationBeforeFirstRequestRetainsUnrelatedInput() {
        var on = true
        val fence = MemoryReplayFence(MemorySwitch.Permit { on })
        val row = JSONObject().put("role", "system").put("content", secret)
        fence.initial(row)
        val prompt = JSONArray().put(row).put(JSONObject().put("role", "user").put("content", "clock"))
        on = false
        assertFalse(fence.project(prompt).toString().contains(secret))
        assertTrue(fence.project(prompt).toString().contains("clock"))
        assertTrue(prompt.toString().contains(secret))
    }

    @Test fun initiallyDisclosedLessonTaintsDerivedMessagesButNotNativeClockEvidence() {
        var on = true
        val fence = MemoryReplayFence(MemorySwitch.Permit { on })
        val row = JSONObject().put("role", "system").put("content", secret)
        fence.initial(row)
        val prompt = JSONArray().put(row).put(JSONObject().put("role", "user").put("content", "clock"))
        assertSame(prompt, fence.project(prompt))
        prompt.put(assistant(toolCall(secret, "get_time", secret)).put("content", secret))
        prompt.put(receipt(secret, "12:00"))
        fence.observe(ToolExecutionRecord(secret, "get_time", true, "12:00"))
        on = false
        val safe = fence.project(prompt)
        assertFalse(safe.toString().contains(secret))
        assertTrue(safe.toString().contains("12:00"))
        assertTrue(safe.toString().contains("clock"))
        assertEquals(safe.getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0).getString("id"),
            safe.getJSONObject(2).getString("tool_call_id"))
        assertSame(safe, fence.project(safe))
        assertThrows(ProviderFailure.Unavailable::class.java) {
            fence.project(JSONArray().put(JSONObject().put("role", "user").put("content", secret)))
        }
    }

    @Test fun restoreHoldCannotRenewInitialAuthorityWithinSameTurn() {
        var available = true
        val fence = MemoryReplayFence(MemorySwitch.Permit { true }) { available }
        val row = JSONObject().put("role", "system").put("content", secret)
        val safe = JSONObject().put("role", "system").put("content", "safe brief")
        fence.initial(row, safe)
        val prompt = JSONArray().put(row)
        available = false
        assertEquals("safe brief", fence.project(prompt).getJSONObject(0).getString("content"))
        available = true
        assertEquals("safe brief", fence.project(prompt).getJSONObject(0).getString("content"))
    }
}
