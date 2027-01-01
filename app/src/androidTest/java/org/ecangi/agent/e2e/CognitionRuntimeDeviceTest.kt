package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitionruntime.CognitionModule
import org.ecangi.agent.iaaa.cognitionruntime.openCognitionJournal
import org.ecangi.agent.iaaa.deepmemory.*
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Actual app chat entry and Android storage, with scripted model and synthetic data only. */
@RunWith(AndroidJUnit4::class)
class CognitionRuntimeDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Test fun chatEntryInvokesRegisteredCognitionAndReceivesDecisiveLocalProof() = runBlocking {
        val registry = ModuleRegistry.forApp(app)
        val originalEnabled = registry.isEnabled(CognitionModule.ID)
        val originalLocal = StrictLocal.on()
        val originalOverride = ModelProviderFactory.modelOverride
        val originalMemory = DeepMemory.enabled
        val tag = UUID.randomUUID().toString()
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "cognition-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "cognition-trash-$tag.json")))
        var requested = false
        var inner = 0
        try {
            assertTrue(registry.setEnabled(CognitionModule.ID, true))
            StrictLocal.set(app, false)
            DeepMemory.enabled = { false }
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val system = messages.optJSONObject(0)?.optString("content").orEmpty()
                    if (system.contains("End with one JSON object and nothing after it")) {
                        inner++
                        assertEquals(0, tools.length())
                        assertEquals("none", toolChoice)
                        assertEquals("125 * 16", messages.getJSONObject(1).getString("content"))
                        return ModelTurn("""{"answer":"2000","assumptions":[]}""", finishReason = "stop")
                    }
                    if (!requested && tools.toString().contains("advanced_reason")) {
                        requested = true
                        return ModelTurn(null, listOf(NativeToolCall("cognition-p15", CognitionModule.REASON,
                            """{"kind":"CALCULATION","stakes":"LOW"}""")))
                    }
                    return ModelTurn("""{"mode":"chat","answer":"2000","citations":[]}""")
                }
            } }
            val answer = withContext(ChatProject("")) {
                ChatTurn.run(app, memory, object : ToolAuthorization {
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                        call.name == CognitionModule.REASON
                }, "125 * 16", emptyList())
            }
            val receipt = JSONObject(answer.toolResults.single { it.name == CognitionModule.REASON }.output)
            assertTrue(requested)
            assertEquals(1, inner)
            assertEquals("VERIFIED", receipt.getString("status"))
            assertEquals("2000", receipt.getString("answer"))
        } finally {
            ModelProviderFactory.modelOverride = originalOverride
            DeepMemory.enabled = originalMemory
            StrictLocal.set(app, originalLocal)
            registry.setEnabled(CognitionModule.ID, originalEnabled)
        }
    }

    /** Same request, different owner-supplied history: actual app entry, scripted provider as boundary probe. */
    @Test fun chatEntryCarriesScopedOwnerHistoryIntoTheAdvancedReasoningProvider() = runBlocking<Unit> {
        val registry = ModuleRegistry.forApp(app)
        val originalEnabled = registry.isEnabled(CognitionModule.ID)
        val originalLocal = StrictLocal.on()
        val originalOverride = ModelProviderFactory.modelOverride
        val originalMemory = DeepMemory.enabled
        val tag = UUID.randomUUID().toString()
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "harmony-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "harmony-trash-$tag.json")))
        try {
            assertTrue(registry.setEnabled(CognitionModule.ID, true))
            StrictLocal.set(app, false)
            DeepMemory.enabled = { false }
            val captured = mutableListOf<String>()
            for (amount in listOf(240, 300)) {
                var asked = false
                ModelProviderFactory.modelOverride = { object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                        if (messages.optJSONObject(0)?.optString("content").orEmpty().contains("End with one JSON object")) {
                            assertEquals(0, tools.length())
                            val data = messages.getJSONObject(1).getString("content")
                            assertTrue(data.contains("eagle_reason_context"))
                            assertTrue(data.contains("Budget $amount USD"))
                            assertFalse(data.contains("assistant guess"))
                            captured += data
                            return ModelTurn("""{"answer":"${amount - 60}","assumptions":[]}""", finishReason = "stop")
                        }
                        if (!asked && tools.toString().contains("advanced_reason")) {
                            asked = true
                            return ModelTurn(null, listOf(NativeToolCall("harmony-reason", CognitionModule.REASON,
                                """{"kind":"CALCULATION","stakes":"LOW"}""")))
                        }
                        return ModelTurn("""{"mode":"chat","answer":"${amount - 60}","citations":[]}""")
                    }
                } }
                val answer = withContext(ChatProject("harmony-$tag")) {
                    ChatTurn.run(app, memory, object : ToolAuthorization {
                        override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                            call.name == CognitionModule.REASON
                    }, "After spending 60, how much remains?", listOf(
                        org.ecangi.agent.cleanv2.components.ChatMessage("user", "Budget $amount USD"),
                        org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "assistant guess")))
                }
                assertTrue(asked)
                val receipt = JSONObject(answer.toolResults.single { it.name == CognitionModule.REASON }.output)
                // The adapter receives different context; its unverified synthetic conclusion is not a proof.
                assertEquals((amount - 60).toString(), receipt.getString("answer"))
                assertNotEquals("VERIFIED", receipt.getString("status"))
                assertTrue(receipt.getBoolean("independent_review_required"))
            }
            assertTrue(captured.any { it.contains("Budget 240 USD") })
            assertTrue(captured.any { it.contains("Budget 300 USD") })
        } finally {
            ModelProviderFactory.modelOverride = originalOverride
            DeepMemory.enabled = originalMemory
            StrictLocal.set(app, originalLocal)
            registry.setEnabled(CognitionModule.ID, originalEnabled)
        }
    }

    @Test fun memoryOffThenOnRevokesExistingCognitionPermitBeforeInnerModelCall() = runBlocking<Unit> {
        val registry = ModuleRegistry.forApp(app)
        val originalEnabled = registry.isEnabled(CognitionModule.ID)
        val originalLocal = StrictLocal.on()
        val originalOverride = ModelProviderFactory.modelOverride
        val originalMemory = DeepMemory.enabled
        val originalOff = MemorySwitch.off(app)
        val tag = UUID.randomUUID().toString()
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "revoke-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "revoke-trash-$tag.json")))
        var outer = 0
        var inner = 0
        try {
            assertTrue(registry.setEnabled(CognitionModule.ID, true))
            StrictLocal.set(app, false)
            MemorySwitch.set(app, false)
            DeepMemory.enabled = { false }
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if (messages.optJSONObject(0)?.optString("content").orEmpty().contains("End with one JSON object")) {
                        inner++
                        return ModelTurn("""{"answer":"2000","assumptions":[]}""", finishReason = "stop")
                    }
                    if (++outer == 1) {
                        MemorySwitch.set(app, true)
                        MemorySwitch.set(app, false)
                        return ModelTurn(null, listOf(NativeToolCall("revoked-cognition", CognitionModule.REASON,
                            """{"kind":"CALCULATION","stakes":"LOW"}""")))
                    }
                    return ModelTurn("""{"mode":"chat","answer":"Synthetic revocation control.","citations":[]}""")
                }
            } }
            val answer = withContext(ChatProject("synthetic-revocation-$tag")) {
                ChatTurn.run(app, memory, object : ToolAuthorization {
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                        call.name == CognitionModule.REASON
                }, "125 * 16", emptyList())
            }
            assertEquals(0, inner)
            val refused = JSONObject(answer.toolResults.single { it.id == "revoked-cognition" }.output)
            assertEquals("COGNITION_NOT_PERMITTED", refused.getString("code"))
        } finally {
            ModelProviderFactory.modelOverride = originalOverride
            DeepMemory.enabled = originalMemory
            MemorySwitch.set(app, originalOff)
            StrictLocal.set(app, originalLocal)
            registry.setEnabled(CognitionModule.ID, originalEnabled)
        }
    }

    @Test fun androidJournalPrimitivesExposeTheFailingStageWithoutOpeningRealData() {
        val root = File(app.cacheDir, "cognition-primitives-${UUID.randomUUID()}")
        assertTrue(root.mkdir())
        val anchor = org.ecangi.agent.iaaa.cognitionruntime.CognitionAnchor(File(root, "anchor.sealed"), CommitGate.ALWAYS)
        val initial = org.ecangi.agent.iaaa.improve.ImprovementHistory.initialize(
            org.ecangi.agent.iaaa.cognitionruntime.ControlledLab.baseline)
        assertTrue("seal", anchor.seal(null, initial.anchor))
        assertEquals("read authenticated genesis", initial.anchor, anchor.read())
        java.nio.channels.FileChannel.open(root.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
        val folder = File(root, "snapshots")
        assertTrue(folder.mkdir())
        val source = java.nio.file.Files.createTempFile(root.toPath(), ".probe-", ".json")
        source.toFile().writeText("synthetic")
        // The RED diagnostic proved Android rejects hard links. The replacement primitive must work here.
        val target = root.toPath().resolve("probe-published")
        java.nio.file.Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        assertEquals("synthetic", target.toFile().readText())
        assertFalse(java.nio.file.Files.exists(source))
        java.nio.channels.FileChannel.open(folder.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
        val journal = org.ecangi.agent.iaaa.improve.AnchoredFileJournal(folder, anchor)
        assertTrue("snapshot publication", journal.materializeSealedInitial(initial, CommitGate.ALWAYS::commit))
        assertEquals("exact snapshot read", initial.anchor, journal.read()?.anchor)
    }

    @Test fun androidLabAnchorIsSealedAndExactHistoryCanReopen() {
        DeviceKey.init(app)
        val root = File(app.cacheDir, "cognition-lab-${UUID.randomUUID()}")
        val opened = openCognitionJournal(root, CommitGate.ALWAYS)
        assertNotNull("bootstrap: anchor=${File(root, "anchor.sealed").isFile}; snapshots=${File(root, "snapshots").list()?.size}", opened)
        val journal = requireNotNull(opened)
        val before = requireNotNull(journal.read())
        assertTrue(MemoryCrypto.isSealed(File(root, "anchor.sealed").readBytes()))
        assertEquals(before, openCognitionJournal(root, CommitGate.ALWAYS)?.read())
        val restored = requireNotNull(org.ecangi.agent.iaaa.improve.ImprovementHistory.restore(before.records, before.anchor))
        val next = requireNotNull(restored.reserveTasks(setOf("a".repeat(64)), 1))
        assertTrue(journal.append(before.anchor, next))
        assertEquals(next.records, openCognitionJournal(root, CommitGate.ALWAYS)?.read()?.records)
        assertFalse(journal.append(before.anchor, next))
        assertEquals(next.anchor, openCognitionJournal(root, CommitGate.ALWAYS)?.read()?.anchor)
    }

    /** Actual Android ChatTurn, registered modules and sealed production lab on synthetic emulator data. */
    @Test fun chatEntryCarriesVerifiedReasonThroughControlledLabTowardDiscovery() = runBlocking<Unit> {
        val registry = ModuleRegistry.forApp(app)
        val learningId = org.ecangi.agent.iaaa.learning.LearningModule.ID
        val originalCognition = registry.isEnabled(CognitionModule.ID)
        val originalLearning = registry.isEnabled(learningId)
        val originalLocal = StrictLocal.on()
        val originalOverride = ModelProviderFactory.modelOverride
        val originalMemory = DeepMemory.enabled
        val tag = UUID.randomUUID().toString()
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "pipeline-notes-$tag.json")),
            MemoryStore(File(app.cacheDir, "pipeline-trash-$tag.json")))
        var outer = 0
        var inner = 0
        try {
            assertTrue(registry.setEnabled(CognitionModule.ID, true))
            assertTrue(registry.setEnabled(learningId, true))
            StrictLocal.set(app, false)
            DeepMemory.enabled = { false }
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val system = messages.optJSONObject(0)?.optString("content").orEmpty()
                    if (system.contains("End with one JSON object and nothing after it")) {
                        assertEquals(0, tools.length())
                        val value = if (++inner == 1) "2001" else "2000"
                        return ModelTurn(JSONObject().put("answer", value).put("assumptions", JSONArray()).toString(),
                            finishReason = "stop")
                    }
                    noLimits(messages)?.let { return it }
                    val call = when (++outer) {
                        1 -> NativeToolCall("pipeline-early", CognitionModule.DISCOVER, "{}")
                        2 -> NativeToolCall("pipeline-reason", CognitionModule.REASON,
                            """{"kind":"CALCULATION","stakes":"LOW"}""")
                        3 -> NativeToolCall("pipeline-review", CognitionModule.IMPROVE, "{}")
                        4 -> NativeToolCall("pipeline-discover", CognitionModule.DISCOVER, "{}")
                        else -> null
                    }
                    return if (call == null) ModelTurn("""{"mode":"chat","answer":"Synthetic review complete.","citations":[]}""")
                        else ModelTurn(null, listOf(call))
                }
            } }
            val answer = withContext(ChatProject("synthetic-pipeline-$tag")) {
                ChatTurn.run(app, memory, object : ToolAuthorization {
                    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                        call.name in setOf(CognitionModule.REASON, CognitionModule.IMPROVE)
                }, "125 * 16", emptyList())
            }
            val receipts = answer.toolResults
            assertEquals("No hidden provider calls beyond bounded reasoning", 2, inner)
            assertEquals("NO_CURRENT_TYPED_HYPOTHESIS", JSONObject(receipts.first { it.id == "pipeline-early" }.output).getString("code"))
            assertEquals("VERIFIED", JSONObject(receipts.first { it.id == "pipeline-reason" }.output).getString("status"))
            val review = JSONObject(receipts.first { it.id == "pipeline-review" }.output)
            assertEquals("SYNTHETIC_OFFLINE_ONLY", review.getString("scope"))
            assertFalse(review.getBoolean("applied"))
            assertTrue("P16 must complete with exact sealed read-back: $review", review.getBoolean("readBack"))
            val discovery = receipts.first { it.id == "pipeline-discover" }
            if (review.optString("status") == "PROPOSED") {
                val result = JSONObject(discovery.output)
                assertEquals("OFFLINE_SIMULATION_OR_NOT_TESTED", result.getString("scope"))
                assertTrue(result.getInt("trials") in 1..128)
                android.util.Log.i("EAGLE_COG_PROOF", "P17_SYNTHETIC_EXECUTED")
            } else {
                assertTrue(review.optString("status") == "REJECTED")
                assertTrue(discovery.output == "DUPLICATE_READ_CALL" ||
                    JSONObject(discovery.output).optString("code") == "NO_CURRENT_TYPED_HYPOTHESIS")
                android.util.Log.i("EAGLE_COG_PROOF", "P17_NOT_TESTED_NO_PROPOSAL")
            }
        } finally {
            ModelProviderFactory.modelOverride = originalOverride
            DeepMemory.enabled = originalMemory
            StrictLocal.set(app, originalLocal)
            registry.setEnabled(CognitionModule.ID, originalCognition)
            registry.setEnabled(learningId, originalLearning)
        }
    }
}
