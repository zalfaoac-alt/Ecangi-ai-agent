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
    private class Script(private val calls: List<NativeToolCall>, private val answer: String) : LLMProvider {
        val offered = mutableSetOf<String>()
        var first = true
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            offered.clear()
            for (i in 0 until tools.length()) offered += tools.getJSONObject(i)
                .getJSONObject("function").getString("name")
            if (first) {
                first = false
                return ModelTurn(null, calls)
            }
            return ModelTurn(answer)
        }
    }
    private val mcp = """{"server":"fixture","tool":"lookup","contract":"synthetic","arguments":{"query":"synthetic input"}}"""
    private val search = """{"query":"synthetic input","toolkit":"fixture"}"""
    private val note = org.ecangi.agent.iaaa.mind.OwnerRequest.Tool()
    private val noted = note.definition.name to ToolPermission.READ_ONLY
    private fun limit(kind: String, words: String) = NativeToolCall(
        "note", note.definition.name, JSONObject().put("goal", "fixture")
        .put("limits", JSONArray().put(JSONObject().put("kind", kind).put("his_words", words))).toString())
    /** [said] = the owner's own words that the mind wrote down as a limit, in whatever language he used. */
    private fun boundary(question: String, kind: String, said: String, call: Pair<String, String>,
                         permitted: Boolean) {
        val (name, args) = call
        val ran = mutableListOf<String>()
        val probe = object : NativeTool {
            override val definition = ToolDefinition(name, "Synthetic connector port",
                JSONObject().put("type", "object"))
            override suspend fun execute(arguments: JSONObject): String {
                ran += name
                return """{"success":true,"server":"fixture","untrusted_server_text":"SYNTHETIC_SOURCE_982"}"""
            }
        }
        val guarded = if (ActionGate.categoryOf(name) != null) ActionGate.guard(probe, ToolPermission.READ_ONLY) else
            probe
        val provider = Script(listOf(limit(kind, said), NativeToolCall("fixture", name, args)), answer)
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, listOf(note, guarded), mapOf(noted, name to ToolPermission.READ_ONLY),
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
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "given_only",
            "Use only these supplied data", "mcp_read" to mcp, false)
    @Test fun suppliedOnlyFrenchBlocksForgedMcpRead() =
        boundary("Utilise uniquement ces données : 2 et 3. Calcule le total.", "given_only", "uniquement ces données",
            "mcp_read" to mcp, false)
    @Test fun suppliedOnlyArabicBlocksForgedMcpRead() =
        boundary("استعمل المعطيات فقط: 2 و3. احسب المجموع.", "given_only", "استعمل المعطيات فقط", "mcp_read" to mcp,
            false)
    @Test fun suppliedOnlyBlocksExternalToolDiscovery() =
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "given_only",
            "Use only these supplied data", "composio_search" to search, false)
    @Test fun suppliedOnlyBlocksForgedWebSearch() =
        boundary("Use only these supplied data: 2 and 3. Calculate the total.", "given_only",
            "Use only these supplied data", "web_search" to search, false)
    @Test fun noWebDoesNotForbidExplicitMcpLookup() =
        boundary("Do not search the web. Use the MCP connector fixture to look up the synthetic entry.", "no_web",
            "Do not search the web", "mcp_read" to mcp, true)
    @Test fun noWebDoesNotForbidExplicitComposioDiscovery() =
        boundary("Do not search the web. Use Composio to find the synthetic connector.", "no_web",
            "Do not search the web", "composio_search" to search, true)
    @Test fun noWebStillBlocksForgedWebSearch() =
        boundary("Do not search the web. Use the MCP connector fixture to look up the synthetic entry.", "no_web",
            "Do not search the web", "web_search" to search, false)

    @Test fun suppliedOnlyKeepsTheRealCalculator() = runBlocking {
        val question = "Use only these supplied data: 2 and 3. Calculate the total."
        val provider = Script(listOf(limit("given_only", "Use only these supplied data"),
            NativeToolCall("calc", "arithmetic", """{"operation":"add","a":2,"b":3}""")), answer)
        val result = NativeToolOrchestrator(provider, listOf(note, ArithmeticNativeTool()),
            mapOf(noted, "arithmetic" to ToolPermission.READ_ONLY), allowModules = false).run(
                question, envelopeMode = true)
        assertTrue(result.toolResults.last().success)
        assertEquals(5.0, JSONObject(result.toolResults.last().output).getDouble("result"), 0.0)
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
            val provider = Script(listOf(limit("given_only", "using only these supplied data"), call), """{"mode":"chat","answer":"Project created.","citations":[]}""")
            val result = runBlocking(PhoneIntents.Owner(question)) {
                NativeToolOrchestrator(provider, listOf(note), mapOf(noted), moduleRegistry = registry)
                    .run(question, envelopeMode = true)
            }
            assertTrue(result.toolResults.last().success)
            assertEquals(listOf("Boundary control"), ProjectTools.store(phone).all().map { it.name })
        } finally {
            shared.set(null, old)
            FakePhone.stop()
        }
    }
}
