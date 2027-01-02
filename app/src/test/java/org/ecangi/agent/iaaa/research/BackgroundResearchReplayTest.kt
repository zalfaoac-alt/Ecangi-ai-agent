package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A real deep-research engine replays native model and web receipts across a fresh engine instance. */
class BackgroundResearchReplayTest {
    @get:Rule val temp = TemporaryFolder()
    private val job = "123e4567-e89b-12d3-a456-426614174000"
    private val pageId = "123e4567-e89b-12d3-a456-426614174001"
    private val question = "Research synthetic job listings."
    private val quote = "Alpha advertises a research analyst position."
    private val file get() = File(temp.root, "research.json")
    private fun journal() = BackgroundResearchJournal(file, job, "v1") { true }

    private class Trace(var failFirstModel: Boolean = false) {
        var plans = 0
        var models = 0
        var searches = 0
        var reads = 0
    }

    private fun model(trace: Trace) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            trace.models++
            if (trace.failFirstModel) throw java.io.IOException("synthetic connection interrupted after dispatch")
            val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                prompt.contains("Write the web searches") -> {
                    trace.plans++
                    """{"queries":[{"query":"synthetic employers","goal":"find jobs"}]}"""
                }
                prompt.contains("Extract every learning") -> """{"learnings":[
                    {"text":"$quote","quote":"$quote","sourceId":"$pageId"}],"followUps":[]}"""
                prompt.contains("Verified learnings") -> """{"mode":"research","answer":"$quote [1]",
                    "citations":[{"n":1,"sourceId":"$pageId","quote":"$quote"}]}"""
                prompt.contains("EAGLE_GOAL_REVIEW_V1") -> """{"allExplicitGoalsAccountedFor":true,
                    "goals":[{"requestQuote":"synthetic job listings","status":"covered",
                    "answerQuote":"$quote [1]","citations":[1]}]}"""
                "Split the request" in prompt || "Judge the state" in prompt || "Which of these pages" in prompt -> "{}"
                else -> error("Unexpected fixture call")
            })
        }
    }

    private fun tool(name: String, run: () -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject) = run()
    }

    private suspend fun run(trace: Trace, stopBeforeWeb: Boolean = false): AgentAnswer {
        val replay = BackgroundResearchReplay(journal().cursor())
        val search = tool("web_search") {
            trace.searches++
            """{"results":[{"url":"https://fixture.example/jobs"}]}"""
        }
        val read = tool("read_web_page") {
            trace.reads++
            """{"success":true,"httpCode":200,"url":"https://fixture.example/jobs","sourceId":"$pageId","text":"$quote"}"""
        }
        return DeepResearchEngine(replay.provider(model(trace)), search, read, observationScope = job, dispatch =
            { call ->
                if (stopBeforeWeb) throw CancellationException("simulated process stopped between operations")
                replay.dispatch(call) { request ->
                    val selected = if (request.name == "web_search") search else read
                    ReturnedToolResult.record(request, selected.execute(JSONObject(request.arguments)))
                }
            }).runAccepted(question)
    }

    @Test fun completedResearchReplaysNoModelOrWebCallsOnRestart() = runBlocking {
        journal().initialize()
        val initial = Trace()
        val first = run(initial)
        assertTrue(JSONObject(first.text).getString("answer").contains(quote))
        val restarted = Trace(failFirstModel = true)
        val second = run(restarted)
        assertEquals(first.text, second.text)
        assertEquals(first.toolResults, second.toolResults)
        assertEquals(0, restarted.models)
        assertEquals(0, restarted.searches)
        assertEquals(0, restarted.reads)
    }

    @Test fun processInterruptionBetweenCompletedModelAndWebOperationResumesWithoutRepeatingPlan() = runBlocking {
        journal().initialize()
        val trace = Trace()
        val stopped = runCatching { run(trace, stopBeforeWeb = true) }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals(1, trace.plans)
        assertEquals(0, trace.searches)
        val result = run(trace)
        assertEquals(1, trace.plans)
        assertEquals(1, trace.searches)
        assertEquals(1, trace.reads)
        assertTrue(JSONObject(result.text).getString("answer").contains(quote))
    }

    @Test fun aLostConnectionPausesTheResearchAndTheNextRunCompletesIt() = runBlocking {
        journal().initialize()
        val trace = Trace(failFirstModel = true)
        val interrupted = runCatching { run(trace) }.exceptionOrNull() as BackgroundResearchJournal.Blocked
        assertEquals(BackgroundResearchJournal.INTERRUPTED, interrupted.code)
        assertEquals("Nothing goes on inside the interrupted run", 1, trace.models)
        assertEquals(0, trace.searches)
        trace.failFirstModel = false
        assertTrue(JSONObject(run(trace).text).getString("answer").contains(quote))
        assertEquals(1, trace.plans)
        assertEquals(1, trace.searches)
        assertEquals(1, trace.reads)
    }

    @Test fun replayRestoresTheNativeLastAllowedModelCallFence() = runBlocking {
        journal().initialize()
        var calls = 0
        val delegate = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                val route = requireNotNull(
                    kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.cognitive.DeepThinking])
                route.escalate("test")
                route.accepts(ModelTurn(null, finishReason = "length"))
                route.accepts(ModelTurn(null, finishReason = "length"))
                route.takeLastTry()
                return ModelTurn("final authorized response")
            }
        }
        kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.cognitive.DeepThinking()) {
            val replay = BackgroundResearchReplay(journal().cursor())
            assertEquals("final authorized response", replay.provider(delegate)
                .complete(JSONArray(), JSONArray(), "none").content)
        }
        kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.cognitive.DeepThinking()) {
            val replay = BackgroundResearchReplay(journal().cursor())
            assertEquals("final authorized response", replay.provider(delegate)
                .complete(JSONArray(), JSONArray(), "none").content)
            assertTrue(!org.ecangi.agent.iaaa.ModelGate.open())
        }
        assertEquals(1, calls)
    }
}
