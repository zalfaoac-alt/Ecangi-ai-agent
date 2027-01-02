package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveReason
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DeepResearchEngineTest {
    private val pageText = "Lebanon solar report. Installed solar capacity reached 1,081 MW at the end of 2024. " +
        "Other text."

    private class Tool(name: String, val handler: (JSONObject) -> String) : NativeTool {
        val calls = mutableListOf<JSONObject>()
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object"}"""))
        override suspend fun execute(arguments: JSONObject): String { synchronized(calls) { calls += arguments };
            return handler(arguments) }
    }

    private fun readTool() = Tool("read_web_page") { args ->
        JSONObject().put("url", args.getString("url")).put("success", true)
            .put("sourceId", UUID.nameUUIDFromBytes(args.getString("url").toByteArray()).toString()).put("text",
                pageText).toString()
    }

    private fun searchTool() = Tool("web_search") { args ->
        val q = args.getString("query").replace(" ", "-")
        JSONObject().put("results", JSONArray()
            .put(JSONObject().put("url", "https://example.org/$q/a")).put(
                JSONObject().put("url", "http://insecure.org/x"))).toString()
    }

    private fun onePage() = Tool("web_search") { """{"results":[{"url":"https://example.org/a"}]}""" }

    private class Script : LLMProvider {
        var calls = 0
        var judged = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            val last = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                last.contains("Judge the state") -> if (judged++ > 0) """{"parts":[{"n":1,"state":"answered"}]}""" else
                    """{"parts":[{"n":1,"state":"open","next":"Who installed it?"}]}"""
                last.contains("Verified learnings") -> {
                    val id = Regex("sourceId: (\\S+)").find(last)!!.groupValues[1]
                    JSONObject().put("mode", "research").put("answer", "Solar capacity reached 1,081 MW in 2024 [1].")
                        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id)
                            .put("quote", "Installed solar capacity reached 1,081 MW at the end of 2024."))).toString()
                }
                last.contains("Extract every learning") -> {
                    val id = Regex("sourceId: (\\S+)").find(last)!!.groupValues[1]
                    """{"learnings":[{"text":"Solar reached 1,081 MW in 2024","sourceId":"$id","quote":"Installed solar capacity reached 1,081 MW at the end of 2024."},
                       {"text":"Invented","sourceId":"$id","quote":"This sentence is not on the page at all."}],"followUps":["Who installed it?"]}"""
                }
                last.contains("Current direction") -> """{"queries":[{"query":"solar installers ${calls}","goal":"follow-up"}]}"""
                else -> """{"queries":[{"query":"lebanon solar capacity","goal":"size"},{"query":"lebanon solar policy","goal":"policy"}]}"""
            })
        }
    }

    @Test fun goesOnWhileAPartIsOpenKeepsOnlyQuotedLearningsAndWritesACitedReport() = runBlocking {
        val search = searchTool()
        val read = readTool()
        val engine = DeepResearchEngine(Script(), search, read)
        val answer = engine.run("Analyze solar power in Lebanon", JSONArray())!!
        val envelope = JSONObject(answer.text)
        assertEquals("research", envelope.getString("mode"))
        assertTrue(answer.toolResults.any { it.name == "read_web_page" && it.success })
        // EAG-002: deep research applies the same receipt rules; no failed or unrecognised result is recorded as
        // success.
        assertTrue(answer.toolResults.all { it.success == org.ecangi.agent.iaaa.ReturnedToolResult.record(it.id,
            it.name, it.output).success })
        assertEquals(listOf("solar installers"), search.calls.map { it.getString("query").substringBeforeLast(" ") }
            .filter { "installers" in it })
        assertTrue(read.calls.none { it.getString("url").startsWith("http://") })
        assertEquals(read.calls.size, read.calls.map { it.getString("url") }.toSet().size)
    }

    @Test fun showsOnlyObservedHostsWhileDeepResearchIsStillInProgress() = runBlocking {
        val journal = LiveExecutionJournal("deep-test")
        val readEntered = CompletableDeferred<Unit>()
        val allowRead = CompletableDeferred<Unit>()
        val reportEntered = CompletableDeferred<Unit>()
        val allowReport = CompletableDeferred<Unit>()
        val read = object : NativeTool {
            override val definition = readTool().definition
            override suspend fun execute(arguments: JSONObject): String {
                readEntered.complete(Unit)
                allowRead.await()
                return webReceipt().toString()
            }
        }
        val script = Script()
        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (messages.getJSONObject(messages.length() - 1).getString("content").contains("Verified learnings")) {
                    reportEntered.complete(Unit)
                    allowReport.await()
                }
                return script.complete(messages, tools, toolChoice)
            }
        }
        val job = launch(journal) {
            assertNotNull(DeepResearchEngine(model, onePage(), read)
                .run("Analyze solar power in Lebanon", JSONArray()))
        }
        try {
            withTimeout(2_000) { readEntered.await() }
            val running = journal.events.value.single()
            assertEquals(LivePhase.RUNNING, running.phase)
            assertNull(running.evidence)
            allowRead.complete(Unit)
            withTimeout(2_000) { reportEntered.await() }
            val observed = journal.events.value.single()
            assertEquals(LivePhase.OBSERVED, observed.phase)
            assertEquals("example.org", observed.evidence?.webHost)
            assertFalse(observed.toString().contains("secret"))
            assertFalse(observed.toString().contains("1,081"))
            allowReport.complete(Unit)
            withTimeout(2_000) { job.join() }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun cancelledOrRejectedReadsNeverCreateAnObservedSource() = runBlocking {
        val rejected = LiveExecutionJournal("deep-rejected")
        val read = Tool("read_web_page") {
            webReceipt().put("success", false).put("httpCode", 403).toString()
        }
        kotlinx.coroutines.withContext(rejected) {
            assertNull(DeepResearchEngine(Script(), onePage(), read)
                .run("Analyze solar power in Lebanon", JSONArray()))
        }
        assertEquals(LivePhase.FAILED, rejected.events.value.single().phase)
        assertEquals(LiveReason.WEB_ACCESS_DENIED, rejected.events.value.single().reason)
        assertNull(rejected.events.value.single().evidence)

        val entered = CompletableDeferred<Unit>()
        val blocked = object : NativeTool {
            override val definition = readTool().definition
            override suspend fun execute(arguments: JSONObject): String {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
                error("unreachable")
            }
        }
        val cancelled = LiveExecutionJournal("deep-cancelled")
        val job = launch(cancelled) {
            DeepResearchEngine(Script(), onePage(), blocked)
                .run("Analyze solar power in Lebanon", JSONArray())
        }
        try {
            withTimeout(2_000) { entered.await() }
        } finally {
            job.cancelAndJoin()
        }
        assertEquals(LivePhase.CANCELLED, cancelled.events.value.single().phase)
        assertNull(cancelled.events.value.single().evidence)
    }

    private fun webReceipt(): JSONObject = JSONObject().put("url", "https://example.org/private?token=secret")
        .put("success", true).put("httpCode", 200).put("truncated", false)
        .put("sourceId", UUID.randomUUID().toString()).put("text", pageText)
        .put("verification", "PUBLIC_PAGE_UNTRUSTED")

    @Test fun nothingVerifiableMeansFallback() = runBlocking {
        val empty = Tool("web_search") { """{"results":[]}""" }
        assertNull(DeepResearchEngine(Script(), empty, readTool()).run("Analyze X", JSONArray()))
    }

    @Test fun lenientParsers() {
        val q = DeepResearchPrompts.typedQueries(
            "Sure! {\"queries\":[{\"query\":\"a b\",\"goal\":\"g\"},{\"query\":\"A B\"},{\"query\":\"c\"}]} done")
        assertEquals(listOf("a b" to "g"), q.map { it.text to it.goal }.take(1))
        val (found, ups) = DeepResearchPrompts.parseExtract(
            "{\"learnings\":[{\"text\":\"t\",\"sourceId\":\"s\",\"quote\":\"q\"},{\"text\":\"\"}],\"followUps\":[\"f\"]}")
        assertEquals(1, found.size)
        assertEquals(listOf("f"), ups)
        assertTrue(DeepResearchPrompts.parseExtract("no json").first.isEmpty())
    }

    @Test fun synthesisFailurePreservesOnlyVerifiedQuotesAndRecordsFailure() = runBlocking {
        val script = Script()
        val failing = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val last = messages.getJSONObject(messages.length() - 1).getString("content")
                if (last.contains("Verified learnings")) throw java.io.IOException("synthetic")
                return script.complete(messages, tools, toolChoice)
            }
        }
        val answer = DeepResearchEngine(failing, searchTool(), readTool())
            .run("Analyze solar power in Lebanon", JSONArray())!!
        val envelope = JSONObject(answer.text)
        assertEquals("research", envelope.getString("mode"))
        assertTrue(envelope.getString("answer").contains("A synthesis was unavailable"))
        assertFalse(envelope.getString("answer").contains("Invented"))
        val citations = envelope.getJSONArray("citations")
        assertTrue(citations.length() > 0)
        for (i in 0 until citations.length()) {
            assertTrue(pageText.contains(citations.getJSONObject(i).getString("quote")))
        }
        assertTrue(answer.toolResults.any { it.name == "deep_research_provider" && !it.transportSuccess })
    }

    private fun onlyAnswering(extract: (String) -> String, judge: () -> String?, seen: MutableList<String>) =
        object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val last = messages.getJSONObject(messages.length() - 1).getString("content")
            synchronized(seen) { seen += last }
            return ModelTurn(when {
                "Split the request" in last -> """{"parts":["How much solar?"]}"""
                "Check the list against" in last -> """{"forgotten":["Since when?"]}"""
                "Extract every learning" in last -> extract(Regex("sourceId: (\\S+)").find(last)!!.groupValues[1])
                "Judge the state" in last -> judge() ?: "I cannot say"
                "Verified learnings" in last -> "Solar capacity reached 1,081 MW in 2024 [1]."
                "EAGLE_GOAL_REVIEW_V1" in last -> "{}"
                else -> """{"queries":[{"query":"solar ${seen.size}","goal":"g"}]}"""
            })
        }
    }
    private val quoted = "Installed solar capacity reached 1,081 MW at the end of 2024."

    /** The case of Dot's audit: one true quote, and nobody able to say whether that is the whole answer. */
    @Test fun aQuoteWithoutAJudgementNeverMakesAResearchComplete() = runBlocking {
        val seen = mutableListOf<String>()
        val model = onlyAnswering({ """{"learnings":[{"text":"1,081 MW in 2024","part":1,"sourceId":"$it","quote":"$quoted"}]}""" }, { null }, seen)
        val answer = DeepResearchEngine(model, onePage(), readTool()).runAccepted("Solar in Lebanon?")
        assertEquals(DeepResearchGate.Status.PARTIAL, answer.researchEvidence!!.status)
        assertTrue("How much solar?" in DeepResearchGate.notice(answer.researchEvidence!!))
        assertTrue("an unreadable judgement is asked for again", seen.count { "Judge the state" in it } >= 2)
    }

    @Test fun whatThePlanForgotIsAddedAndOnePassageCountsForEachPartItAnswers() = runBlocking {
        val seen = mutableListOf<String>()
        val model = onlyAnswering({ """{"learnings":[{"text":"1,081 MW in 2024","part":[1,2],"sourceId":"$it","quote":"$quoted"}]}""" },
            { """{"parts":[{"n":1,"state":"answered"},{"n":2,"state":"answered"}]}""" }, seen)
        val answer = DeepResearchEngine(model, onePage(), readTool()).runAccepted("Solar in Lebanon, and since when?")
        assertEquals(DeepResearchGate.Status.COMPLETE, answer.researchEvidence!!.status)
        val judged = seen.first { "Judge the state" in it }
        assertEquals("under both parts", 2, Regex("found: 1,081 MW").findAll(judged).count())
        val report = seen.first { "Verified learnings" in it }
        assertEquals("told to the writer once", 1, Regex("\\[L\\d+]").findAll(report).count())
        assertTrue("Since when?" in report)
    }
}
