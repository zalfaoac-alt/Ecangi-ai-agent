package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.LocalExtractor
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Fresh emulator, synthetic project and fake model only. Exercise the actual chat-to-learning transition. */
@RunWith(AndroidJUnit4::class)
class MemoryTurnPermitDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    // The production launch returns before persistence completes. Join the already-launched real children,
    // not a sleep or a stand-in for learning. The private field is inspected only in this diagnostic test.
    private suspend fun awaitLearning() {
        val field = DeepMemory::class.java.getDeclaredField("scope").apply { isAccessible = true }
        val scope = field.get(DeepMemory) as CoroutineScope
        val job = requireNotNull(scope.coroutineContext[Job])
        withTimeout(30_000) { job.children.toList().joinAll() }
    }

    private suspend fun runCase(revokeDuringOuter: Boolean): Boolean {
        val priorMemory = DeepMemory.enabled
        val priorOverride = ModelProviderFactory.modelOverride
        val priorExtraction = DeepMemory.cloudExtraction(app)
        val priorOff = MemorySwitch.off(app)
        val priorLocal = StrictLocal.on()
        val tag = "Fixture" + UUID.randomUUID().toString().replace("-", "").take(16)
            .map { if (it.isDigit()) 'g' + (it - '0') else it }.joinToString("")   // a run of digits would rightly be taken for a card number and not remembered
        val project = "memory-permit-$tag"
        val prompt = "I love $tag"
        val expected = LocalExtractor.extract(prompt, rememberOrders = false).single().text
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "permit-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "permit-trash-$tag.json")))
        var calls = 0
        try {
            awaitLearning()
            assertFalse("test requires the ordinary non-stopped state", ScreenPolicy.stopped.get())
            StrictLocal.set(app, false)
            MemorySwitch.set(app, false)
            DeepMemory.setCloudExtraction(app, false)
            DeepMemory.enabled = { true }
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if (++calls == 1 && revokeDuringOuter) {
                        MemorySwitch.set(app, true)
                        assertTrue(MemorySwitch.off(app))
                        MemorySwitch.set(app, false)
                        assertFalse(MemorySwitch.off(app))
                    }
                    return ModelTurn("""{"mode":"chat","answer":"synthetic learning permit control","citations":[]}""")
                }
            } }
            val answer = withContext(ChatProject(project)) {
                ChatTurn.run(app, memory, object : ToolAuthorization {
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = false
                }, prompt, emptyList())
            }
            assertTrue("outer fake provider actually entered", calls > 0)
            assertTrue("reply is retained", answer.text.contains("synthetic learning permit control"))
            awaitLearning()
            val facts = DeepMemory.facts(app)
            assertTrue("the actual synthetic memory store is readable", facts.healthy() && !facts.refused)
            return facts.all().any { !it.trashed && it.project == project && it.text == expected }
        } finally {
            awaitLearning()
            ModelProviderFactory.modelOverride = priorOverride
            DeepMemory.enabled = priorMemory
            DeepMemory.setCloudExtraction(app, priorExtraction)
            MemorySwitch.set(app, priorOff)
            StrictLocal.set(app, priorLocal)
        }
    }

    @Test fun ordinaryTurnStillLearnsTheProjectFact() = runBlocking<Unit> {
        assertTrue("fresh nonrevoked turn must actually learn", runCase(false))
    }

    @Test fun oldTurnCannotLearnAfterOffOnDuringOuterProvider() = runBlocking<Unit> {
        assertFalse("revoked turn must not regain learning permission from the new ON state", runCase(true))
    }
}
