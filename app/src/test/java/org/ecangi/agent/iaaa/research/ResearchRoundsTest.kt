package org.ecangi.agent.iaaa.research

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A whole research of ordinary size: what it asks, in which mode, how long it waits, and what a cut costs. */
class ResearchRoundsTest {
    @get:Rule val folder = TemporaryFolder()
    private val job = "123e4567-e89b-12d3-a456-426614174000"
    private val question = "Research synthetic job listings."
    private fun id(url: String) = UUID.nameUUIDFromBytes(url.toByteArray()).toString()
    private fun quote(url: String) = "The office ${id(url).take(8)} advertises a research analyst position."

    /** [step]: how long a fast reply takes; a deep one takes eight times as long and a page half of it. */
    private inner class World(val step: Long, val failAt: Int = -1) {
        val asked = ConcurrentLinkedQueue<Pair<String, Boolean>>()
        val tools = ConcurrentLinkedQueue<String>()

        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
                val deep = coroutineContext[DeepThinking]?.deep == true
                val kind = listOf("Write up to" to "plan", "Extract up to" to "extract", "Verified learnings" to "report",
                    "EAGLE_GOAL_REVIEW_V1" to "review").first { it.first in prompt }.second
                asked += kind to deep
                if (asked.size == failAt) throw java.io.IOException("connection cut")
                delay(if (deep) step * 8 else step)
                return ModelTurn(reply(kind, prompt))
            }
        }

        private fun reply(kind: String, prompt: String): String {
            val sources = Regex("sourceId: (\\S+)\\s+URL: (\\S+)").findAll(prompt).map { it.groupValues[2] }.toList()
            return when (kind) {
                "plan" -> JSONObject().put("queries", JSONArray(List(3) {
                    JSONObject().put("query", "query " + prompt.hashCode().toString(16) + " $it").put("goal", "goal $it")
                })).toString()
                "extract" -> JSONObject().put("learnings", JSONArray(sources.map {
                    JSONObject().put("text", quote(it)).put("quote", quote(it)).put("sourceId", id(it))
                })).put("followUps", JSONArray().put("who else?")).toString()
                "report" -> {
                    val source = Regex("sourceId: (\\S+)").find(prompt)!!.groupValues[1]
                    val said = Regex("quote: \"([^\"]+)\"").find(prompt)!!.groupValues[1]
                    JSONObject().put("mode", "research").put("answer", "$said [1]").put("citations", JSONArray()
                        .put(JSONObject().put("n", 1).put("sourceId", source).put("quote", said))).toString()
                }
                else -> """{"allExplicitGoalsAccountedFor":false,"goals":[]}"""
            }
        }

        private fun tool(name: String, run: (JSONObject) -> String) = object : NativeTool {
            override val definition = ToolDefinition(name, name, JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                tools += name
                delay(step / 2)
                return run(arguments)
            }
        }
        val search = tool("web_search") { args ->
            val name = args.getString("query").replace(' ', '-')
            JSONObject().put("results", JSONArray(List(4) { JSONObject().put("url", "https://s$it.example/$name") })).toString()
        }
        val read = tool("read_web_page") { args ->
            val url = args.getString("url")
            JSONObject().put("success", true).put("httpCode", 200).put("url", url).put("sourceId", id(url))
                .put("text", quote(url)).toString()
        }

        suspend fun run(lanes: Int, cursor: BackgroundResearchJournal.Cursor): AgentAnswer {
            val replay = BackgroundResearchReplay(cursor)
            return withContext(DeepThinking().apply { escalate("research") }) {
                DeepResearchEngine(replay.provider(model), search, read, observationScope = job, lanes = lanes,
                    dispatch = { call -> replay.dispatch(call) { request ->
                        val selected = if (request.name == "web_search") search else read
                        ReturnedToolResult.record(request, selected.execute(JSONObject(request.arguments)))
                    } }).runAccepted(question)
            }
        }
    }

    private fun journal(name: String) =
        BackgroundResearchJournal(File(folder.root, name), job, "v1") { true }

    private fun research(name: String, world: World, lanes: Int = 4): AgentAnswer = runBlocking {
        world.run(lanes, journal(name).cursor())
    }

    @Test fun onlyTheReportAndItsReviewThinkDeeply() {
        val world = World(0)
        journal("a").initialize()
        research("a", world)
        assertEquals(setOf("plan" to false, "extract" to false, "report" to true, "review" to true), world.asked.toSet())
        assertEquals(9, world.tools.count { it == "web_search" })
        assertEquals(18, world.tools.count { it == "read_web_page" })
    }

    @Test fun independentStepsWaitTogetherAndTheReportIsTheSame() {
        fun timed(name: String, lanes: Int): Pair<Long, AgentAnswer> {
            journal(name).initialize()
            val from = System.nanoTime()
            val answer = research(name, World(40), lanes)
            return (System.nanoTime() - from) / 1_000_000 to answer
        }
        val (strict, one) = timed("strict", 1)
        val (beside, other) = timed("beside", 4)
        println("RESEARCH TIME one by one $strict ms, together $beside ms")
        assertEquals(one.text, other.text)
        assertEquals(one.toolResults, other.toolResults)
        assertTrue("$beside of $strict ms", beside < strict * 3 / 4)
    }

    @Test fun aCutAnywhereIsRepairedByTheNextRunWithTheSameReport() {
        journal("whole").initialize()
        val whole = World(2)
        val expected = research("whole", whole)
        for (at in 1..whole.asked.size) {
            journal("cut$at").initialize()
            val first = World(2, failAt = at)
            val failure = runCatching { research("cut$at", first) }.exceptionOrNull()
            if (at < whole.asked.size) assertEquals(BackgroundResearchJournal.INTERRUPTED,
                (failure as BackgroundResearchJournal.Blocked).code)
            val second = World(2)
            val answer = research("cut$at", second)
            assertEquals(expected.text, answer.text)
            assertEquals(expected.toolResults, answer.toolResults)
            assertEquals("One question is repeated, no page", whole.asked.size + 1, first.asked.size + second.asked.size)
            assertEquals(whole.tools.size, first.tools.size + second.tools.size)
        }
    }
}
