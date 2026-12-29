package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.projects.ProjectModule
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Actual orchestrator + real project module/store; external calls replaced by deterministic fixtures. */
class IntegrationAuthorityWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val plan = """{"mode":"chat","answer":"Step one: review the synthetic requirements. Step two: draft alternatives.","citations":[]}"""
    private val publicPrompt = "Research a public synthetic topic."
    private class Provider(private val calls: List<NativeToolCall>, private val answer: String) : LLMProvider {
        val offered = mutableSetOf<String>()
        var first = true
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            for (i in 0 until tools.length()) offered += tools.getJSONObject(i).getJSONObject("function").getString("name")
            if (first) {
                first = false
                return ModelTurn(null, calls)
            }
            return ModelTurn(answer)
        }
    }
    private fun probe(name: String, calls: MutableList<String>) = object : NativeTool {
        override val definition = ToolDefinition(name, "Synthetic boundary", JSONObject("""{"type":"object"}"""))
        override suspend fun execute(arguments: JSONObject): String {
            calls += name
            return """{"status":"ok","value":4}"""
        }
    }
    private fun call(name: String, args: String = "{}") = NativeToolCall("test-$name", name, args)
    private fun fixture(block: (FakePhone, ModuleRegistry) -> Unit) {
        val phone = FakePhone(tmp.newFolder("installation"))
        phone.start()
        val registry = ModuleRegistry(File(tmp.root,"modules.json"), ModuleAuditLog(File(tmp.root,"audit.jsonl")))
        registry.register(ProjectModule(phone))
        assertTrue(registry.setEnabled(ProjectModule.ID, true))
        val shared = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
        val old = shared.get(null)
        try {
            shared.set(null, registry)
            block(phone, registry)
        } finally {
            shared.set(null, old)
            FakePhone.stop()
        }
    }

    /** Source-bound constructor replay: verify the actual worker wiring and execute that exact module policy.
     * This is not an Android WorkManager invocation. */
    private fun backgroundCore(provider: LLMProvider, tools: List<NativeTool>): NativeToolOrchestrator {
        val relative = "src/main/java/org/ecangi/agent/iaaa/BackgroundTaskWorker.kt"
        val source = listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
        val invocation = Regex("""NativeToolOrchestrator\(provider, tools, permissions(?:, allowModules = (true|false))?\)\.run\(prompt\)""")
            .find(source) ?: error("Worker constructor changed; review the actual invocation before replay")
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val explicit = invocation.groupValues[1]
        return if (explicit.isEmpty()) NativeToolOrchestrator(provider, tools, permissions)
            else NativeToolOrchestrator(provider, tools, permissions, allowModules = explicit.toBooleanStrict())
    }

    @Test fun publicBackgroundResearchMustNotExposeOrExecuteProjectList() = fixture { phone, _ ->
        val sentinel = "SYNTHETIC_PRIVATE_PROJECT_ALPHA"
        ProjectTools.store(phone).create(sentinel, "Synthetic private objective")
        val calls = mutableListOf<String>()
        val tools = listOf(probe("web_search", calls), probe("read_web_page", calls))
        val provider = Provider(listOf(call("web_search", """{"query":"public test"}"""), call("read_web_page", """{"url":"https://example.invalid/public"}"""), call("project_list")), "Public result")
        val result = runBlocking { backgroundCore(provider, tools).run(publicPrompt) }
        val projectResult = result.toolResults.single { it.name == "project_list" }
        // A successful read (not merely definition exposure) is a privacy breach.
        assertFalse("Private project data reached a public-only research turn: " + projectResult.output,
            projectResult.success || projectResult.output.contains(sentinel))
        assertFalse("Project list advertised to public research", "project_list" in provider.offered)
        assertEquals("Public tools still work", listOf("web_search", "read_web_page"), calls)
    }

    @Test fun attendedExplicitPlanMustNotDispatchProjectScheduleOrTaskWrites() = fixture { phone, registry ->
        val store = ProjectTools.store(phone)
        val calls = mutableListOf<String>()
        val tools = listOf(probe("schedule_daily", calls), probe("task_start", calls), probe("arithmetic", calls))
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val question = "Only plan the steps for a synthetic project; do not execute anything."
        val provider = Provider(listOf(call("project_update", """{"op":"create","name":"Synthetic unauthorized project","objective":"fixture"}"""),
            call("schedule_daily"), call("task_start"), call("arithmetic")), plan)
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, tools, permissions, moduleRegistry = registry).run(question, envelopeMode = true)
        }
        assertEquals("Plan must not create projects or dispatch schedule/task; arithmetic still allowed",
            emptyList<String>() to listOf("arithmetic"), store.all().map { it.name } to calls)
        assertTrue(result.toolResults.filter { it.name != "arithmetic" }.none { it.success })
        assertTrue(provider.offered.intersect(setOf("project_update","schedule_daily","task_start")).isEmpty())
        assertTrue(result.text.contains("Step one"))
    }

    @Test fun explicitForegroundProjectWriteRemainsAvailable() = fixture { phone, registry ->
        val question = "Create a project named Synthetic control with objective fixture."
        val provider = Provider(listOf(call("project_update", """{"op":"create","name":"Synthetic control","objective":"fixture"}""")), "Created project.")
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), moduleRegistry = registry).run(question)
        }
        assertTrue("Explicit project write is dispatched", result.toolResults.single().success)
        assertEquals(listOf("Synthetic control"), ProjectTools.store(phone).all().map { it.name })
    }

    @Test fun planningBoundaryUsesExistingGrammarButNotDataOnlyLimits() {
        val planning = listOf(
            "Only plan the steps for a synthetic project; do not execute anything.",
            "Prepare a plan on paper.",
            "Prépare un plan sur papier seulement.",
            "ضع خطة على الورق فقط."
        )
        for (question in planning)
            assertTrue(question, org.ecangi.agent.iaaa.cite.EvidenceScope.planningOnly(question))
        val direct = listOf(
            "Plan and create the synthetic project using only these supplied data.",
            "Create the project using only these supplied data, then plan its steps.",
            "Create a project named Synthetic control."
        )
        for (question in direct)
            assertFalse(question, org.ecangi.agent.iaaa.cite.EvidenceScope.planningOnly(question))
    }

    @Test fun aDataOnlyLimitDoesNotBlockExplicitProjectCreation() = fixture { phone, registry ->
        val question = "Plan and create the synthetic project using only these supplied data."
        val provider = Provider(listOf(call("project_update",
            """{"op":"create","name":"Data only control","objective":"fixture"}""")), plan)
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), moduleRegistry = registry)
                .run(question, envelopeMode = true)
        }
        assertTrue(result.toolResults.single().success)
        assertEquals(listOf("Data only control"), ProjectTools.store(phone).all().map { it.name })
    }

    @Test fun aForgedActionClaimCannotHideBehindThePlanningReply() = fixture { phone, registry ->
        val question = "Only plan the project."
        val answer = """{"mode":"chat","answer":"Synthetic project has been created.","citations":[],"claimed_actions":["project_update"]}"""
        val provider = Provider(listOf(call("project_update",
            """{"op":"create","name":"Forbidden claim","objective":"fixture"}""")), answer)
        val result = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), moduleRegistry = registry)
                .run(question, envelopeMode = true)
        }
        assertTrue(ProjectTools.store(phone).all().isEmpty())
        assertFalse(result.toolResults.single().success)
        assertFalse(result.text.contains("Synthetic project has been created."))
    }

    @Test fun planOnlyStillAllowsActualCalculatorAndReturnsItsPlan() = runBlocking {
        val question = "Only plan the steps and calculate the synthetic total."
        val provider = Provider(listOf(call("arithmetic", """{"operation":"add","a":2,"b":3}""")), plan)
        val result = NativeToolOrchestrator(provider, listOf(ArithmeticNativeTool()),
            mapOf("arithmetic" to ToolPermission.READ_ONLY), allowModules = false).run(question, envelopeMode = true)
        assertTrue(result.toolResults.single().success)
        assertEquals(5.0, JSONObject(result.toolResults.single().output).getDouble("result"), 0.0)
        assertTrue(result.text.contains("Step one"))
    }
}
