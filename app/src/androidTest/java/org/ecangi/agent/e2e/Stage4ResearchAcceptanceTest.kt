package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.research.DeepResearchEngine
import org.ecangi.agent.iaaa.research.ResearchCheckpoint
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class Stage4ResearchAcceptanceTest {
    private val quote = "The synthetic report records 42 measured units."
    private val url = "https://research-fixture.invalid/report"
    private class Tool(name: String, private val value: String) : NativeTool {
        var calls = 0
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject): String = value.also { calls++ }
    }
    private fun search() = Tool("web_search", """{"results":[{"url":"$url"}]}""")
    private fun read() = Tool("read_web_page", """{"sourceId":"synthetic-source","success":true,"url":"$url","text":"$quote"}""")
    private fun provider(interrupt: Boolean) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val request = messages.getJSONObject(messages.length() - 1).getString("content")
            return when {
                request.contains("Verified learnings") && interrupt -> ModelTurn(null, finishReason = "length")
                request.contains("Verified learnings") -> ModelTurn(
                    """{"mode":"research","answer":"The synthetic report records 42 measured units [1].","citations":[{"n":1,"sourceId":"synthetic-source","quote":"$quote"}]}""")
                request.contains("Extract up to") -> ModelTurn(
                    """{"learnings":[{"text":"42 measured units","sourceId":"synthetic-source","quote":"$quote"}],"followUps":[]}""")
                else -> ModelTurn("""{"queries":[{"query":"synthetic report","goal":"count the units"}]}""")
            }
        }
    }

    @Test fun androidEncryptedResearchResumeUsesRetainedEvidenceWithoutRepeatingReads() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(ctx)
        assertNotNull(DeviceKey.get())
        val profile = Files.createTempDirectory(ctx.cacheDir.toPath(), "research-fixture").toFile()
        try {
            fun checkpoint() = ResearchCheckpoint.forTurn(profile, "synthetic session", "turn", false)!!
            val q = "Analyze the synthetic public report."
            val search = search(); val read = read()
            val first = DeepResearchEngine(provider(true), search, read, breadth = 1, depth = 1, checkpoint = checkpoint())
            assertNull(first.run(q, JSONArray()))
            assertTrue(first.resumePending)
            assertEquals(1, search.calls); assertEquals(1, read.calls)
            assertTrue(checkpoint().hasSaved())
            assertTrue(profile.walkTopDown().filter { it.isFile }.any { MemoryCrypto.isSealed(it.readBytes()) })

            val notRepeatedSearch = search(); val notRepeatedRead = read()
            val fresh = DeepResearchEngine(provider(false), notRepeatedSearch, notRepeatedRead,
                breadth = 1, depth = 1, checkpoint = checkpoint())
            val answer = fresh.run(q, JSONArray())
            assertNotNull(answer)
            assertTrue(answer!!.toolResults.any { it.name == "read_web_page" && it.output.contains(quote) })
            assertEquals(0, notRepeatedSearch.calls); assertEquals(0, notRepeatedRead.calls)
            assertTrue(checkpoint().hasSaved()) // UI has not durably published the assistant result yet.
            val offline = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                    error("completed report must not call a provider")
            }
            val redelivered = DeepResearchEngine(offline, notRepeatedSearch, notRepeatedRead,
                breadth = 1, depth = 1, checkpoint = checkpoint()).run(q, JSONArray())
            assertEquals(answer!!.text, redelivered?.text)
            assertTrue(checkpoint().markDelivered())
            assertFalse(checkpoint().hasSaved())
        } finally { profile.deleteRecursively() }
        Unit
    }

    @Test fun androidTemporaryTurnDoesNotWriteAResearchCheckpoint() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = Files.createTempDirectory(ctx.cacheDir.toPath(), "research-private").toFile()
        try {
            val checkpoint = ResearchCheckpoint.forTurn(profile, "synthetic session", "private-turn", false)!!
            withContext(TemporaryChat) {
                assertNull(DeepResearchEngine(provider(true), search(), read(), breadth = 1, depth = 1,
                    checkpoint = checkpoint).run("Analyze the synthetic public report.", JSONArray()))
            }
            assertTrue(profile.listFiles().orEmpty().isEmpty())
            assertFalse(checkpoint.hasSaved())
        } finally { profile.deleteRecursively() }
        Unit
    }
}
