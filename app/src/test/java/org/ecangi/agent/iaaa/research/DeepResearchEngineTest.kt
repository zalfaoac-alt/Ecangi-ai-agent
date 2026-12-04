package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DeepResearchEngineTest {
    private val pageText = "Lebanon solar report. Installed solar capacity reached 1,081 MW at the end of 2024. Other text."

    private class Tool(name: String, val handler: (JSONObject) -> String) : NativeTool {
        val calls = mutableListOf<JSONObject>()
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object"}"""))
        override suspend fun execute(arguments: JSONObject): String { synchronized(calls) { calls += arguments }; return handler(arguments) }
    }

    private fun readTool() = Tool("read_web_page") { args ->
        JSONObject().put("url", args.getString("url")).put("success", true)
            .put("sourceId", UUID.nameUUIDFromBytes(args.getString("url").toByteArray()).toString()).put("text", pageText).toString()
    }

    private fun searchTool() = Tool("web_search") { args ->
        val q = args.getString("query").replace(" ", "-")
        JSONObject().put("results", JSONArray()
            .put(JSONObject().put("url", "https://example.org/$q/a")).put(JSONObject().put("url", "http://insecure.org/x"))).toString()
    }

    private class Script(val critic: Boolean = false) : LLMProvider {
        var calls = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            val last = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                critic && last.startsWith("Report:") -> "- The report ignores counter-evidence."
                critic && last.contains("independent reviewer found") ->
                    """{"mode":"research","answer":"Revised report.","citations":[]}"""
                last.contains("Verified learnings") -> {
                    val id = Regex("sourceId: (\\S+)").find(last)!!.groupValues[1]
                    JSONObject().put("mode", "research").put("answer", "Solar capacity reached 1,081 MW in 2024 [1].")
                        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id)
                            .put("quote", "Installed solar capacity reached 1,081 MW at the end of 2024."))).toString()
                }
                last.contains("Extract up to 5 learnings") -> {
                    val id = Regex("sourceId: (\\S+)").find(last)!!.groupValues[1]
                    """{"learnings":[{"text":"Solar reached 1,081 MW in 2024","sourceId":"$id","quote":"Installed solar capacity reached 1,081 MW at the end of 2024."},
                       {"text":"Invented","sourceId":"$id","quote":"This sentence is not on the page at all."}],"followUps":["Who installed it?"]}"""
                }
                else -> """{"queries":[{"query":"lebanon solar capacity","goal":"size"},{"query":"lebanon solar policy","goal":"policy"}]}"""
            })
        }
    }

    @Test fun researchesRecursivelyKeepsOnlyQuotedLearningsAndWritesACitedReport() = runBlocking {
        val search = searchTool()
        val read = readTool()
        val engine = DeepResearchEngine(Script(), search, read, breadth = 2, depth = 2)
        val answer = engine.run("Analyze solar power in Lebanon", JSONArray())!!
        val envelope = JSONObject(answer.text)
        assertEquals("research", envelope.getString("mode"))
        assertTrue(answer.toolResults.any { it.name == "read_web_page" && it.success })
        assertTrue(search.calls.size >= 3)
        assertTrue(read.calls.none { it.getString("url").startsWith("http://") })
        assertEquals(read.calls.size, read.calls.map { it.getString("url") }.toSet().size)
    }

    @Test fun nothingVerifiableMeansFallback() = runBlocking {
        val empty = Tool("web_search") { """{"results":[]}""" }
        assertNull(DeepResearchEngine(Script(), empty, readTool()).run("Analyze X", JSONArray()))
    }

    private fun interruptedStage(marker: String, reason: String) = object : LLMProvider {
        val script = Script()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val issued = script.complete(messages, tools, toolChoice)
            val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
            return if (marker in prompt) issued.copy(finishReason = reason) else issued
        }
    }

    @Test fun aTruncatedQueryPlanCannotLaunchSearchEvenWhenItsJsonLooksComplete() = runBlocking {
        val search = searchTool()
        val read = readTool()
        assertNull(DeepResearchEngine(interruptedStage("Write up to", "length"), search, read)
            .run("Analyze solar in Lebanon", JSONArray()))
        assertTrue(search.calls.isEmpty())
        assertTrue(read.calls.isEmpty())
    }

    @Test fun anIncompleteExtractionCannotBecomeASourcedReport() = runBlocking {
        val search = searchTool()
        val read = readTool()
        assertNull(DeepResearchEngine(interruptedStage("Extract up to", "content_filter"), search, read, depth = 1)
            .run("Analyze solar in Lebanon", JSONArray()))
        assertTrue(read.calls.isNotEmpty())
    }

    @Test fun aTruncatedReportIsNotPublishedEvenWithAValidEnvelope() = runBlocking {
        val search = searchTool()
        val read = readTool()
        assertNull(DeepResearchEngine(interruptedStage("Verified learnings", "length"), search, read, depth = 1)
            .run("Analyze solar in Lebanon", JSONArray()))
        assertTrue(read.calls.isNotEmpty())
    }

    @Test fun researchCancellationIsNeverAnOrdinaryEmptyResponse() = runBlocking {
        val stop = kotlinx.coroutines.CancellationException("fixture")
        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = throw stop
        }
        val search = searchTool()
        assertSame(stop, runCatching { DeepResearchEngine(model, search, readTool())
            .run("Analyze solar in Lebanon", JSONArray()) }.exceptionOrNull())
        assertTrue(search.calls.isEmpty())
    }

    @get:org.junit.Rule val checkpointFolder = org.junit.rules.TemporaryFolder()

    @Test fun freshEngineResumesAtReportWithSameEvidenceAndNoNewSearch() = runBlocking {
        val folder = checkpointFolder.newFolder()
        withKey {
            val firstSearch = searchTool()
            val firstRead = readTool()
            val pending = DeepResearchEngine(interruptedStage("Verified learnings", "length"), firstSearch, firstRead,
                breadth = 1, depth = 1, checkpoint = handle(folder, "same"))
            val question = "Analyze the public solar report"
            assertNull(pending.run(question, JSONArray()))
            assertTrue(pending.resumePending)
            assertTrue(handle(folder, "same").hasSaved())
            assertEquals(1, firstSearch.calls.size)
            assertEquals(1, firstRead.calls.size)
            val searchAgain = searchTool()
            val readAgain = readTool()
            val resumed = DeepResearchEngine(Script(), searchAgain, readAgain, breadth = 1, depth = 1,
                checkpoint = handle(folder, "same"))
            val answer = resumed.run(question, JSONArray())!!
            assertTrue(answer.toolResults.any { it.name == "read_web_page" && it.output.contains(pageText) })
            assertEquals(4, answer.modelRounds) // plan, extraction, interrupted report, successful report
            assertTrue(searchAgain.calls.isEmpty())
            assertTrue(readAgain.calls.isEmpty())
            assertTrue(handle(folder, "same").hasSaved())   // completion is not a durable transcript acknowledgment
            val shouldNeverRun = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                    error("A completed report must not call the model again")
            }
            val replaySearch = searchTool()
            val replayRead = readTool()
            val restarted = DeepResearchEngine(shouldNeverRun, replaySearch, replayRead, breadth = 1, depth = 1,
                checkpoint = handle(folder, "same"))
            assertEquals(answer, restarted.run(question, JSONArray()))
            assertTrue(replaySearch.calls.isEmpty() && replayRead.calls.isEmpty())
            assertTrue(handle(folder, "same").markDelivered())
            assertFalse(handle(folder, "same").hasSaved())
            assertFalse(handle(folder, "same").markDelivered())
        }
    }

    @Test fun retryOfIncompleteExtractionReusesThePageFromTheCheckpoint() = runBlocking {
        val folder = checkpointFolder.newFolder()
        withKey {
            val q = "Analyze the same public solar report"
            val firstSearch = searchTool()
            val firstRead = readTool()
            assertNull(DeepResearchEngine(interruptedStage("Extract up to", "length"), firstSearch, firstRead,
                breadth = 1, depth = 1, checkpoint = handle(folder, "extract")).run(q, JSONArray()))
            assertEquals(1, firstRead.calls.size)
            val search = searchTool()
            val read = readTool()
            val answer = DeepResearchEngine(Script(), search, read,
                breadth = 1, depth = 1, checkpoint = handle(folder, "extract")).run(q, JSONArray())
            assertNotNull(answer)
            assertTrue(search.calls.isEmpty())
            assertTrue(read.calls.isEmpty())
        }
    }

    @Test fun temporaryChatNeverTouchesCheckpointEvenIfCallerProvidedOne() = runBlocking {
        val folder = checkpointFolder.newFolder()
        val cp = handle(folder, "private")
        withKey {
            kotlinx.coroutines.withContext(org.ecangi.agent.cleanv2.TemporaryChat) {
                assertNull(DeepResearchEngine(interruptedStage("Verified learnings", "length"), searchTool(), readTool(),
                    breadth = 1, depth = 1, checkpoint = cp).run("Analyze this report", JSONArray()))
            }
            assertTrue(folder.listFiles()!!.isEmpty())
            assertFalse(cp.hasSaved())
        }
    }

    private fun handle(dir: java.io.File, id: String) =
        ResearchCheckpoint.forTurn(dir, "session", id, privateTurn = false)!!

    private suspend fun withKey(block: suspend () -> Unit) {
        val key = org.ecangi.agent.iaaa.deepmemory.DeviceKey
        key.resetForTests()
        key.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 21 }, "AES") }
        try { block() } finally { key.override = null; key.resetForTests() }
    }

    @Test fun lenientParsers() {
        val q = DeepResearchPrompts.parseQueries("Sure! {\"queries\":[{\"query\":\"a b\",\"goal\":\"g\"},{\"query\":\"A B\"},{\"query\":\"c\"}]} done", 3)
        assertEquals(listOf("a b" to "g"), q)
        val (found, ups) = DeepResearchPrompts.parseExtract("{\"learnings\":[{\"text\":\"t\",\"sourceId\":\"s\",\"quote\":\"q\"},{\"text\":\"\"}],\"followUps\":[\"f\"]}")
        assertEquals(1, found.size)
        assertEquals(listOf("f"), ups)
        assertTrue(DeepResearchPrompts.parseExtract("no json").first.isEmpty())
    }

    private fun withCritic(keepOriginal: Boolean): String = runBlocking {
        DeepResearchEngine(Script(critic = true), searchTool(), readTool(), breadth = 1, depth = 1,
            preferOriginal = { _, _, _ -> keepOriginal }, critic = true).run("Analyze solar power in Lebanon", JSONArray())!!.text
    }

    @Test fun worseCriticRevisionIsDiscarded() =
        assertTrue(JSONObject(withCritic(true)).getString("answer").startsWith("Solar capacity"))

    @Test fun betterCriticRevisionIsKept() =
        assertEquals("Revised report.", JSONObject(withCritic(false)).getString("answer"))
}
