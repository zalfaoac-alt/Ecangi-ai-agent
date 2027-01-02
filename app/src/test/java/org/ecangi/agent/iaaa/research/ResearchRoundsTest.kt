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
import org.ecangi.agent.iaaa.progress.LoggedWatch
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkWatch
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
    private val now = java.util.concurrent.atomic.AtomicInteger()
    /** The most that waited at the same moment. */
    private val together = java.util.concurrent.atomic.AtomicInteger()
    private suspend fun waiting(time: Long) {
        together.accumulateAndGet(now.incrementAndGet(), ::maxOf)
        try { delay(time) } finally { now.decrementAndGet() }
    }

    private inner class World(val step: Long, val failAt: Int = -1, val log: WorkLog? = null,
                              val meanwhile: (Int) -> Unit = {}) {
        val prompts = ConcurrentLinkedQueue<String>()
        val asked = ConcurrentLinkedQueue<Pair<String, Boolean>>()
        val tools = ConcurrentLinkedQueue<String>()

        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
                val deep = coroutineContext[DeepThinking]?.deep == true
                val kind = listOf("Split the request" to "parts", "Check the list against" to "check",
                    "Write the web searches" to "plan", "Which of these pages" to "choose",
                    "Judge the state" to "judge", "Extract every learning" to "extract",
                        "Verified learnings" to "report",
                    "EAGLE_GOAL_REVIEW_V1" to "review").first { it.first in prompt }.second
                asked += kind to deep
                prompts += prompt
                meanwhile(asked.size)
                if (asked.size == failAt) throw java.io.IOException("connection cut")
                waiting(if (deep) step * 8 else step)
                return ModelTurn(reply(kind, prompt))
            }
        }

        private fun reply(kind: String, prompt: String): String {
            val sources = Regex("sourceId: (\\S+)\\s+URL: (\\S+)").findAll(prompt).map { it.groupValues[2] }.toList()
            return when (kind) {
                "parts" -> """{"parts":["goal 0","goal 1","goal 2"]}"""
                "choose", "check" -> "{}"
                // The first part needs a second look; everything else is answered at once.
                "judge" -> JSONObject().put("parts", JSONArray(List(9) {
                    val open = it == 0 && Regex("\\(open\\): ").findAll(prompt).count() > 1
                    JSONObject().put("n", it + 1).put("state", if (open) "open" else "answered").put(
                        "next", "the smaller offices")
                })).toString()
                "plan" -> JSONObject().put("queries", JSONArray(List(2) {
                    JSONObject().put("query", "query " + prompt.hashCode().toString(16) + " $it").put(
                        "goal", "goal $it")
                })).toString()
                "extract" -> JSONObject().put("learnings", JSONArray(sources.map {
                    JSONObject().put("text", quote(it)).put("quote", quote(it)).put("sourceId", id(it))
                })).put("followUps", JSONArray().put("who else?")).put("news", "An analyst is wanted").toString()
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
                waiting(step / 2)
                return run(arguments)
            }
        }
        val search = tool("web_search") { args ->
            val name = args.getString("query").replace(' ', '-')
            JSONObject().put("results", JSONArray(List(4) { JSONObject().put("url", "https://s$it.example/$name") }))
                .toString()
        }
        val read = tool("read_web_page") { args ->
            val url = args.getString("url")
            JSONObject().put("success", true).put("httpCode", 200).put("url", url).put("sourceId", id(url))
                .put("declared", JSONObject().put("date", "2026").put("publisher", "An Office")).put("text", quote(url))
                    .toString()
        }

        suspend fun run(lanes: Int, cursor: BackgroundResearchJournal.Cursor): AgentAnswer {
            val replay = BackgroundResearchReplay(cursor)
            return withContext(DeepThinking().apply { escalate("research") }) {
                DeepResearchEngine(replay.provider(model), search, read, observationScope = job, lanes = lanes,
                    watch = log?.let { LoggedWatch(it, replay::orders) } ?: WorkWatch.Silent,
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
        assertEquals(listOf("parts", "check", "plan", "choose", "extract", "judge").map { it to false }.toSet() +
            setOf("report" to true, "review" to true), world.asked.toSet())
        assertEquals(8, world.tools.count { it == "web_search" })
        assertEquals(16, world.tools.count { it == "read_web_page" })
    }

    @Test fun independentStepsWaitTogetherAndTheReportIsTheSame() {
        fun timed(name: String, lanes: Int): Pair<Long, AgentAnswer> {
            journal(name).initialize()
            val from = System.nanoTime()
            val answer = research(name, World(40), lanes)
            return (System.nanoTime() - from) / 1_000_000 to answer
        }
        val (strict, one) = timed("strict", 1)
        assertEquals("one by one", 1, together.getAndSet(0))
        val (beside, other) = timed("beside", 4)
        println("RESEARCH TIME one by one $strict ms, together $beside ms")
        assertEquals(one.text, other.text)
        assertEquals(one.toolResults, other.toolResults)
        // The clock of a busy machine decides nothing (run 53235890812): what counts is how many waited at the same
        // moment.
        assertTrue("${together.get()} together", together.get() in 3..4)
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
            assertEquals("One question is repeated, no page", whole.asked.size + 1, first.asked.size +
                second.asked.size)
            assertEquals(whole.tools.size, first.tools.size + second.tools.size)
        }
    }

    private fun log(name: String) = WorkLog(File(folder.root, "log-$name"))

    @Test fun whatItDidIsWrittenDownAsItHappensAndOnlyThat() {
        val log = log("course")
        journal("course").initialize()
        research("course", World(0, log = log))
        val events = log.state().events
        val planned = events.filter { it.kind == WorkLog.Kind.PLANNED }.map { it.key }.toSet()
        assertEquals(setOf("goal 0", "goal 1", "goal 2"), planned)
        assertEquals(planned, events.filter { it.kind == WorkLog.Kind.CLOSED }.map { it.key }.toSet())
        assertEquals("An analyst is wanted", events.first { it.kind == WorkLog.Kind.FOUND }.text)
        assertTrue(events.indexOfFirst { it.kind == WorkLog.Kind.PLANNED } < events.indexOfFirst {
            it.kind == WorkLog.Kind.READING })
        assertEquals(WorkLog.Kind.WRITING, events.last().kind)
    }

    @Test fun anotherDirectionIsFollowedWithoutStartingAgainAndReachesTheReport() {
        val log = log("turn")
        journal("turn").initialize()
        val world = World(0, log = log) { if (it == 2) log.order(WorkLog.Wish.CHANGE, "only Beirut") }
        research("turn", world)
        val plans = world.prompts.filter { "Write the web searches" in it }
        assertTrue("the new direction has its own searches",
            plans.any { "The owner now asks for this: only Beirut" in it })
        assertTrue("the first round is not repeated", plans.count { "answer now: goal 1" in it } == 1)
        val report = world.prompts.first { "Verified learnings" in it }
        assertTrue(question in report && "only Beirut" in report)
        assertEquals("only Beirut", log.state().events.first { it.kind == WorkLog.Kind.CHANGED }.text)
    }

    @Test fun anOrderGivenWhileTheLastPagesAreReadIsStillFollowed() {
        val log = log("late")
        journal("late").initialize()
        val whole = World(0); journal("plain").initialize(); research("plain", whole)
        val last = whole.asked.indexOfLast { it.first == "extract" } + 1
        val world = World(0, log = log) { if (it == last) log.order(WorkLog.Wish.CHANGE, "salaries too") }
        research("late", world)
        assertTrue(world.asked.size > whole.asked.size)
        assertTrue("salaries too" in world.prompts.first { "Verified learnings" in it })
    }

    @Test fun givingWhatItHasEndsTheSearchAndStillWritesTheReport() {
        val log = log("enough")
        journal("enough").initialize()
        val world = World(0, log = log) { if (it == 3) log.order(WorkLog.Wish.FINISH) }
        val answer = research("enough", world)
        assertEquals(6, world.tools.count { it == "web_search" })
        assertEquals(1, world.asked.count { it.first == "report" })
        assertTrue("advertises" in answer.text)
    }

    @Test fun aCutAfterAnOrderTakesTheSameTurnsAgain() {
        fun world(log: WorkLog, failAt: Int = -1) =
            World(0, failAt, log) { if (it == 2) log.order(WorkLog.Wish.CHANGE, "only Beirut") }
        journal("sound").initialize()
        val sound = world(log("sound"))
        val expected = research("sound", sound)
        val at = sound.asked.indexOfFirst { it.first == "report" } + 1
        journal("torn").initialize()
        runCatching { research("torn", world(log("torn"), at)) }
        val again = World(0, log = WorkLog(File(folder.root, "log-torn")))
        val answer = research("torn", again)
        assertEquals(expected.text, answer.text)
        assertEquals(expected.toolResults, answer.toolResults)
        assertEquals("nothing is searched twice", 0, again.tools.size)
    }

    /**
     * Dot M5-15, M5-16: what he is told is being read, and what a page says about itself, stand apart and can be read.
     */
    @Test fun sitesAndWhatAPageSaysOfItselfAreSeparated() {
        val log = log("apart")
        journal("apart").initialize()
        val world = World(0, log = log)
        research("apart", world)
        val reading = log.state().events.filter { it.kind == WorkLog.Kind.READING }.map { it.text }
        assertTrue(reading.toString(), reading.any { it.startsWith("s0.example, s1.example") })
        assertTrue(world.prompts.any { "date: 2026; publisher: An Office" in it ||
            "publisher: An Office; date: 2026" in it })
    }
}
