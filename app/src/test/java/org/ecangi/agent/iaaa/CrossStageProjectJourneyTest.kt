package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.mind.MindNote
import org.ecangi.agent.iaaa.mind.OwnerRequest.Limit
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.FakePhone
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

/** Planning -> explicit authorization -> real persistence/reopen -> scoped public research. */
class CrossStageProjectJourneyTest {
    @get:Rule val dir = TemporaryFolder()
    private class Model(private val calls: List<NativeToolCall>) : LLMProvider {
        var invocations = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (invocations++ == 0) ModelTurn(null, calls)
            else ModelTurn("""{"mode":"chat","answer":"Synthetic request answered.","citations":[]}""")
    }

    @Test fun aPlanCannotWriteButAnExplicitDecisionSurvivesRestartAndCannotLeakToPublicResearch() {
        val phone = FakePhone(dir.newFolder("phone"))
        phone.start()
        fun registry(): ModuleRegistry {
            val r = ModuleRegistry(File(dir.root,"modules.json"), ModuleAuditLog(File(dir.root,"audit.jsonl")))
            r.register(ProjectModule(phone))
            assertTrue(r.setEnabled(ProjectModule.ID, true))
            return r
        }
        try {
            val first = registry()
            val project = "Synthetic private roadmap"
            val create = """{"op":"create","name":"$project","objective":"Synthetic objective"}"""
            fun ask(registry: ModuleRegistry, question: String, id: String, args: String, limit: String? = null) =
                runBlocking(PhoneIntents.Owner(question)) {
                    NativeToolOrchestrator(Model(listOfNotNull(limit?.let { MindNote.limit(Limit.PLAN_ONLY, it) },
                        NativeToolCall(id,"project_update",args))), listOf(MindNote.tool), mapOf(MindNote.permission),
                            moduleRegistry = registry).run(question, envelopeMode = true)
                }
            val plan = ask(first, "Only plan the project without executing.", "plan", create, "without executing")
            assertFalse(plan.toolResults.last().success)
            assertTrue(ProjectTools.store(phone).all().isEmpty())
            val direct = ask(first, "Create the project now.", "create", create)
            assertTrue(direct.toolResults.single().success)
            val note = ask(first, "Record the decision in the project.", "record",
                """{"op":"record","name":"$project","kind":"decision","text":"Synthetic decision"}""")
            assertTrue(note.toolResults.single().success)
            val old = ProjectTools.store(phone).all().single()
            phone.start() // same synthetic installation key, fresh store and registry instances
            val reopened = registry()
            val persisted = ProjectTools.store(phone).all().single()
            assertEquals(old, persisted)
            assertEquals("Synthetic decision", persisted.entries.single().text)
            val publicCalls = mutableListOf<String>()
            val public = object : NativeTool {
                override val definition = ToolDefinition("web_search","Synthetic public search",JSONObject("{}"))
                override suspend fun execute(arguments: JSONObject): String {
                    publicCalls += arguments.optString("query")
                    return """{"results":[]}"""
                }
            }
            val result = runBlocking {
                NativeToolOrchestrator(Model(listOf(NativeToolCall("public","web_search","""{"query":"public fixture"}"""),
                    NativeToolCall("private","project_list","{}"))), listOf(public),
                    mapOf("web_search" to ToolPermission.READ_ONLY), moduleRegistry = reopened, allowModules = false)
                    .run("Research a public synthetic topic.")
            }
            assertEquals(listOf("public fixture"), publicCalls)
            assertFalse(result.toolResults.single { it.name == "project_list" }.success)
            assertFalse(result.toolResults.any { it.output.contains(project) })
            assertEquals(persisted, ProjectTools.store(phone).all().single())
        } finally { FakePhone.stop() }
    }
}
