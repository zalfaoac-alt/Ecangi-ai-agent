package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CognitionModuleTest {
    private fun registry(): ModuleRegistry {
        val dir = Files.createTempDirectory("cognition-registry").toFile()
        val r = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        r.register(CognitionModule(r, { "FREE_ONLY" }, { emptyList() }, { null }))
        r.enableByDefault(CognitionModule.ID)
        return r
    }

    @Test fun actualOrchestratorRoutesTheOwnerQuestionThroughP15WithoutTools() = runBlocking {
        val r = registry()
        val exact = "Compare the two supplied logic scenarios"
        var outer = 0
        var inner = 0
        val p = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (toolChoice == "none") {
                    inner++
                    assertEquals(0, tools.length())
                    assertEquals(exact, messages.getJSONObject(1).getString("content"))
                    return ModelTurn("""{"answer":"A","assumptions":[]}""", finishReason = "stop")
                }
                outer++
                return if (outer == 1) ModelTurn(null, listOf(NativeToolCall("c1", "advanced_reason",
                    """{"kind":"LOGIC","stakes":"LOW"}"""))) else ModelTurn("analysis complete")
            }
        }
        val answer = withContext(PhoneIntents.Owner(exact) + ChatProject("")) {
            NativeToolOrchestrator(p, emptyList(), emptyMap(), moduleRegistry = r).run(exact)
        }
        assertEquals(1, answer.toolResults.size)
        assertEquals("advanced_reason", answer.toolResults.single().name)
        val receipt = JSONObject(answer.toolResults.single().output)
        assertTrue(receipt.getBoolean("ok"))
        assertNotEquals("VERIFIED", receipt.getString("status"))
        assertEquals("A", receipt.getString("answer"))
        assertTrue(inner in 1..3)
    }

    @Test fun allThreeToolsAreExposedAndDisableRemovesThem() {
        val r = registry()
        assertEquals(setOf("advanced_reason","controlled_improvement","discovery_trial"),
            r.enabledTools().map { it.tool.definition.name }.toSet())
        assertEquals(ToolPermission.APPROVAL_REQUIRED,
            r.enabledTools().single { it.tool.definition.name == "controlled_improvement" }.permission)
        assertTrue(r.setEnabled(CognitionModule.ID, false))
        assertTrue(r.enabledTools().isEmpty())
    }
}
