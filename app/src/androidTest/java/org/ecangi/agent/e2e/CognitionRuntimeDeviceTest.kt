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
}
