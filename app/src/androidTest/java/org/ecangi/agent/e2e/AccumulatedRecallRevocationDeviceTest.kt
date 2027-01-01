package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Actual ChatTurn: previously authorized recall is already in a fake provider request. Revoke before next request. */
@RunWith(AndroidJUnit4::class)
class AccumulatedRecallRevocationDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private enum class Switch { ON, OFF, OFF_ON }
    private data class Seen(val before: Boolean, val following: Boolean)

    private suspend fun exercise(mode: Switch): Seen {
        val priorOff = MemorySwitch.off(app)
        val priorMemory = DeepMemory.enabled
        val priorOverride = ModelProviderFactory.modelOverride
        val priorLocal = StrictLocal.on()
        val tag = UUID.randomUUID().toString().take(8)
        val label = "fixture orchard $tag"
        val marker = "amber atlas synthetic note $tag"
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "recall-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "recall-trash-$tag.json")))
        val after = mutableListOf<String>()
        var requested = false
        var before = false
        var clockRequested = false
        try {
            DeviceKey.init(app)
            assertFalse("fresh emulator must not be stopped", ScreenPolicy.stopped.get())
            StrictLocal.set(app, false)
            MemorySwitch.set(app, false)
            // Prevent automatic enrichment/learning; only the explicit native recall call can fetch this note.
            DeepMemory.enabled = { false }
            memory.remember(label, marker)
            assertEquals(marker, memory.recall(label).single().value)
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if (!requested && tools.toString().contains("\"recall\"")) {
                        assertFalse("marker must not already be in the first provider context", messages.toString().contains(marker))
                        requested = true
                        return ModelTurn(null, listOf(NativeToolCall("recall-before-switch", "recall",
                            JSONObject().put("key", label).toString())))
                    }
                    if (requested && !clockRequested) {
                        before = messages.toString().contains(marker)
                        assertTrue("control: authorized prior recall reached the second fake provider request", before)
                        assertTrue("ordinary local clock is offered", tools.toString().contains("\"get_time\""))
                        clockRequested = true
                        if (mode != Switch.ON) {
                            MemorySwitch.set(app, true)
                            assertTrue(MemorySwitch.off(app))
                            if (mode == Switch.OFF_ON) {
                                MemorySwitch.set(app, false)
                                assertFalse(MemorySwitch.off(app))
                            }
                        }
                        return ModelTurn(null, listOf(NativeToolCall("clock-after-switch", "get_time", "{}")))
                    }
                    if (clockRequested) after.add(messages.toString())
                    return ModelTurn("""{"mode":"chat","answer":"synthetic recall boundary","citations":[]}""")
                }
            } }
            val answer = withContext(ChatProject("")) {
                ChatTurn.run(app, memory, object : ToolAuthorization {
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = false
                }, "Recall the saved note named $label and check the current device time", emptyList())
            }
            assertTrue("native recall was offered and requested before revocation", requested)
            assertTrue("normal conversation may still answer", answer.text.contains("synthetic recall boundary"))
            assertTrue("ordinary clock was requested", clockRequested)
            assertTrue("ordinary clock executes", answer.toolResults.any { it.id == "clock-after-switch" && it.success })
            assertTrue("subsequent fake model call occurred", after.isNotEmpty())
            return Seen(before, after.any { it.contains(marker) })
        } finally {
            ModelProviderFactory.modelOverride = priorOverride
            DeepMemory.enabled = priorMemory
            MemorySwitch.set(app, priorOff)
            StrictLocal.set(app, priorLocal)
        }
    }

    @Test fun accumulatedRecallStaysAvailableWhenPermitRemainsOn() = runBlocking<Unit> {
        val seen = exercise(Switch.ON)
        assertTrue("authorized earlier request contains the actual note", seen.before)
        assertTrue("control: later request retains the authorized note", seen.following)
    }

    @Test fun accumulatedRecallMustNotBeResentAfterOff() = runBlocking<Unit> {
        val seen = exercise(Switch.OFF)
        assertTrue("authorized earlier request contains the actual note", seen.before)
        assertFalse("already accumulated synthetic note reached a new provider request after OFF", seen.following)
    }

    @Test fun accumulatedRecallMustNotBeResentAfterOffOn() = runBlocking<Unit> {
        val seen = exercise(Switch.OFF_ON)
        assertTrue("authorized earlier request contains the actual note", seen.before)
        assertFalse("already accumulated synthetic note reached a new provider request after OFF/ON", seen.following)
    }
}
