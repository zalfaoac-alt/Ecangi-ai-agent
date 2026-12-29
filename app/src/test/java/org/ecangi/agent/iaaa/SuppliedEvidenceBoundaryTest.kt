package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.projects.ProjectModule
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Three language contracts, two separate provider boundaries, negative and positive controls.
 *  Model + transport are synthetic; actual orchestrator, scope, policy, guard and calculator run. */
class SuppliedEvidenceBoundaryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val answer = """{"mode":"chat","answer":"The synthetic total is 5.","citations":[]}"""
    private class Script(private val call: NativeToolCall, private val answer: String) : LLMProvider {
        val offered = mutableSetOf<String>()
        var first = true
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            for (i in 0 until tools.length()) offered += tools.getJSONObject(i)
                .getJSONObject("function").getString("name")
            if (first) {
                first = false
                return ModelTurn(null, listOf(call))
            }
            return ModelTurn(answer)
        }
    }
    private val mcp = """{"server":"fixture","tool":"lookup","contract":"synthetic","arguments":{"query":"synthetic input"}}"""
    private val search = """{"query":"synthetic input","toolkit":"fixture"}"""
    private fun boundary(question: String, name: String, args: String, permitted: Boolean) {
        val ran = mutableListOf<String>()
        val probe = object : NativeTool {
            override val definition = ToolDefinition(name, "Synthetic connector port",
                JSONObject().put("type", "object"))
            override suspend fun execute(arguments: JSONObject): String {
                ran += name
                return """{"success":true,"server":"fixture","untrusted_server_text":"SYNTHETIC_SOURCE_982"}"""
            }
        }
        val guarded = if (ActionGate.categoryOf(name) != null) ActionGate.guard(probe, ToolPermission.READ_ONLY) else probe
        val provider = Script(NativeToolCall("fixture", name, args), answer)
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, listOf(guarded), mapOf(name to ToolPermission.READ_ONLY),
                allowModules = false).run(question, envelopeMode = true)
        }
        val record = result.toolResults.single { it.name == name }
        // Assert the actual port invocation, not merely model output/definition visibility.
        assertEquals("dispatch=$ran offered=${provider.offered} receipt=${record.output}", permitted, ran.isNotEmpty())
        assertEquals(permitted, name in provider.offered)
        assertEquals(permitted, record.success)
        if (!permitted) {
            assertEquals("OUTSIDE_EVIDENCE_SCOPE", record.output)
            assertFalse(record.output.contains("SYNTHETIC_SOURCE_982"))
        }
    }

    @Test fun suppliedOnlyEnglishBlocksForgedMcpRead() =
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "mcp_read", mcp, false)
    @Test fun suppliedOnlyFrenchBlocksForgedMcpRead() =
        boundary("Utilise uniquement ces données : 2 et 3. Calcule le total.", "mcp_read", mcp, false)
    @Test fun suppliedOnlyArabicBlocksForgedMcpRead() =
        boundary("استعمل المعطيات فقط: 2 و3. احسب المجموع.", "mcp_read", mcp, false)
    @Test fun suppliedOnlyBlocksExternalToolDiscovery() =
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "composio_search", search, false)
    @Test fun suppliedOnlyBlocksForgedWebSearch() =
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "web_search", search, false)
    @Test fun noWebDoesNotForbidExplicitMcpLookup() =
        boundary("Do not search the web. Use the MCP connector fixture to look up the synthetic entry.", "mcp_read", mcp, true)
    @Test fun noWebDoesNotForbidExplicitComposioDiscovery() =
        boundary("Do not search the web. Use Composio to find the synthetic connector.", "composio_search", search, true)
    @Test fun noWebStillBlocksForgedWebSearch() =
        boundary("Do not search the web. Use the MCP connector fixture to look up the synthetic entry.", "web_search", search, false)

    @Test fun suppliedOnlyKeepsTheRealCalculator() = runBlocking {
        val question = "Use only these supplied data: 2 and 3. Calculate the total."
        val provider = Script(NativeToolCall("calc", "arithmetic", """{"operation":"add","a":2,"b":3}"""), answer)
        val result = NativeToolOrchestrator(provider, listOf(ArithmeticNativeTool()),
            mapOf("arithmetic" to ToolPermission.READ_ONLY), allowModules = false).run(question, envelopeMode = true)
        assertTrue(result.toolResults.single().success)
        assertEquals(5.0, JSONObject(result.toolResults.single().output).getDouble("result"), 0.0)
    }

    @Test fun dataOnlyDoesNotBlockExplicitLocalProjectWrite() {
        val phone = FakePhone(tmp.newFolder("installation"))
        phone.start()
        val shared = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
        val old = shared.get(null)
        try {
            val registry = ModuleRegistry(File(tmp.root, "modules.json"), ModuleAuditLog(File(tmp.root, "audit.jsonl")))
            registry.register(ProjectModule(phone))
            assertTrue(registry.setEnabled(ProjectModule.ID, true))
            shared.set(null, registry)
            val question = "Create a project using only these supplied data: name Boundary control, objective fixture."
            val call = NativeToolCall("write", "project_update",
                """{"op":"create","name":"Boundary control","objective":"fixture"}""")
            val provider = Script(call, """{"mode":"chat","answer":"Project created.","citations":[]}""")
            val result = runBlocking(PhoneIntents.Owner(question)) {
                NativeToolOrchestrator(provider, emptyList(), emptyMap(), moduleRegistry = registry)
                    .run(question, envelopeMode = true)
            }
            assertTrue(result.toolResults.single().success)
            assertEquals(listOf("Boundary control"), ProjectTools.store(phone).all().map { it.name })
        } finally {
            shared.set(null, old)
            FakePhone.stop()
        }
    }
}
