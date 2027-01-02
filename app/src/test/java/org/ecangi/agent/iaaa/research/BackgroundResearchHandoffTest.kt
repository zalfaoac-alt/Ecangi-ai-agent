package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.mind.MindNote
import org.ecangi.agent.iaaa.mind.OwnerRequest.Limit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.createResearch
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The actual native semantic-entry route must hand off exactly once instead of executing web research inline. */
class BackgroundResearchHandoffTest {
    @get:Rule val folder = TemporaryFolder()
    private val turn = "123e4567-e89b-12d3-a456-426614174000"
    private val store get() = BackgroundTaskStore(folder.root)
    private val request = "Conduct a deep public research study about synthetic jobs and salaries."
    private data class Trace(var queued: Int = 0, var searches: Int = 0, var subject: String? = null)

    private suspend fun run(question: String, trace: Trace, signal: Boolean = true, scheduleConfirmed: Boolean = true,
        note: NativeToolCall? = null): AgentAnswer {
        val scheduler = object : BackgroundTaskController.Scheduler {
            private val jobs = mutableSetOf<String>()
            override fun enqueue(taskId: String, append: Boolean) { if (scheduleConfirmed) jobs += taskId }
            override fun cancel(taskId: String) { jobs.remove(taskId) }
            override fun isActive(taskId: String) = taskId in jobs
        }
        val controller = BackgroundTaskController(store, scheduler, File(folder.root, "research"))
        val handoff: suspend (String, String) -> AgentAnswer? = { exact, subject ->
            trace.queued++
            val receipt = controller.createResearch(ResearchTaskSpec(turn, exact, null, "a".repeat(64), subject))
            ResearchBackgroundHandoff.respond(exact, receipt)
        }
        var first = true
        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (first && signal) {
                    first = false
                    return ModelTurn(null, listOfNotNull(note, NativeToolCall("research", DeepThinking.NAME,
                        JSONObject().put("reason", "needs research").put("research", true)
                            .apply { if (trace.subject != null) put("subject", trace.subject) }.toString())))
                }
                first = false
                val p = messages.getJSONObject(messages.length() - 1).getString("content")
                return if (p.contains("Write the web searches"))
                    ModelTurn("""{"queries":[{"query":"synthetic hiring","goal":"jobs"}]}""")
                else ModelTurn("""{"mode":"chat","answer":"Fixture response.","citations":[]}""")
            }
        }
        val search = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                trace.searches++
                return """{"results":[]}"""
            }
        }
        val read = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "", JSONObject())
            override suspend fun execute(arguments: JSONObject) = error("no source in fixture")
        }
        val tools = listOf(MindNote.tool, DeepThinking.Tool(), search, read)
        return NativeToolOrchestrator(model, tools, tools.associate { it.definition.name to ToolPermission.READ_ONLY },
            allowModules = false, researchHandoff = handoff).run(question, envelopeMode = true)
    }

    @Test fun realTypedDecisionQueuesExactlyOneTaskAndSkipsInlineResearch() = runBlocking {
        val trace = Trace()
        val answer = run(request, trace)
        assertEquals(1, trace.queued)
        assertEquals(0, trace.searches)
        val task = store.list().single()
        assertEquals(request, task.research?.question)
        assertTrue(answer.toolResults.any { it.name == "background_research" && it.output.contains(task.id) })
        assertTrue(answer.lastCallUsed)
        assertTrue(answer.text.contains("saved and scheduled"))
    }

    /** «Look into the second one in depth»: the research must know what the second one is. */
    @Test fun aFollowUpCarriesWhatItRefersToIntoTheResearch() = runBlocking {
        val subject = "Salaries of data analysts in Beirut"
        run("Research the second one in depth.", Trace(subject = subject))
        val spec = requireNotNull(store.list().single().research)
        assertEquals("Research the second one in depth.", spec.question)
        assertTrue(spec.request.startsWith(spec.question) && spec.request.contains(subject))
    }

    @Test fun unconfirmedNativeReceiptSurvivesTheRealOrchestratorWithoutASecondModelCall() = runBlocking {
        val trace = Trace()
        val answer = run(request, trace, scheduleConfirmed = false)
        assertEquals(1, trace.queued)
        assertEquals(0, trace.searches)
        assertTrue(answer.lastCallUsed)
        assertTrue(answer.text.contains("scheduling is unconfirmed"))
        assertTrue(answer.toolResults.single().output.contains(store.list().single().id))
    }

    @Test fun suppliedOnlyAndPlanningOnlyRequestsCannotQueueEvenWithModelProposal() = runBlocking {
        val trace = Trace()
        run("Do not search the web. Use only the supplied data. $request", trace,
            note = MindNote.limit(Limit.NO_WEB, "Do not search the web"))
        run("Plan only, without executing: $request", trace, note = MindNote.limit(Limit.PLAN_ONLY, "Plan only"))
        assertEquals(0, trace.queued)
        assertTrue(store.list().isEmpty())
    }

    /** Writing down what he wants first must not push the long study out of the background. */
    @Test fun anUnderstoodRequestStillGoesToTheBackground() = runBlocking {
        val trace = Trace()
        run(request, trace, note = NativeToolCall("note", "understand_request", """{"goal":"a full study"}"""))
        assertEquals(1, trace.queued)
        assertEquals(0, trace.searches)
    }

    @Test fun temporaryChatAndNoSemanticDecisionCannotPersistTask() = runBlocking {
        val trace = Trace()
        withContext(TemporaryChat) { run(request, trace) }
        run(request, trace, signal = false)
        assertEquals(0, trace.queued)
        assertTrue(store.list().isEmpty())
    }
}
