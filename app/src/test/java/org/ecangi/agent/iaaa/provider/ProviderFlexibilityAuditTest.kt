package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.BackupExtras
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

/** Claude's audit of phase 4 at bf99d6cd. Each test states what the owner may expect; no production code is changed. */
class ProviderFlexibilityAuditTest {
    @get:Rule val folder = TemporaryFolder()

    @Before fun key() {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { key }
    }

    @After fun noKey() { DeviceKey.override = null }

    private fun stream(vararg events: String): ModelTurn = OpenAiCompatibleProvider.turn(
        ProviderStream.read(Buffer().writeUtf8((events.toList() + "[DONE]").joinToString("") { "data: $it\n\n" })))

    /** The form OpenRouter documents: its usage chunk repeats the finish reason beside an empty delta. */
    @Test fun openRoutersDocumentedUsageChunkDoesNotLoseTheAnswer() {
        val turn = stream(
            """{"choices":[{"index":0,"delta":{"role":"assistant","content":"Hello"},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""",
            """{"choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":"stop"}],""" +
                """"usage":{"prompt_tokens":4,"completion_tokens":1,"cost":0}}""")
        assertEquals("Hello", turn.content)
    }

    /** Gemini's compatible endpoint ends a streamed tool call with "stop". */
    @Test fun aStreamedToolCallThatEndsWithStopIsNotDroppedInSilence() {
        val turn = stream("""{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function",""" +
            """"function":{"name":"read","arguments":"{\"x\":1}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
        assertEquals(listOf("read"), turn.toolCalls.map { it.name })
    }

    /** The same endpoint sends whole calls without an index. */
    @Test fun wholeStreamedToolCallsWithoutAnIndexAreKept() {
        fun call(id: String) = """{"choices":[{"index":0,"delta":{"tool_calls":[{"id":"$id","type":"function",""" +
            """"function":{"name":"read_$id","arguments":"{}"}}]},"finish_reason":null}]}"""
        val turn = stream(call("a"), call("b"), """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""")
        assertEquals(listOf("read_a", "read_b"), turn.toolCalls.map { it.name })
    }

    /** A zero-price provider that answers 503 has done nothing and costs nothing; another free one is ready. */
    @Test fun aFreeProviderThatIsDownDoesNotEndTheConversationWhileAnotherFreeOneIsReady() = runBlocking {
        fun free(name: String, answer: () -> ModelTurn) = FreeFirstRoute.Candidate(name, { true },
            object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = answer()
        }, FreeFirstRoute.Routing(name, dynamic = true))
        val pool = listOf(free("down") { throw CompatibleHttpError(503) }, free("ready") { ModelTurn("ok") })
        val route = FreeFirstRoute({ true }, { false }, { emptyList() }, { "none" }, dynamicCandidates = { pool })
        assertEquals("ok", route.attempt(JSONArray(), JSONArray(), "auto")?.content)
    }

    /** Provider settings that cannot be opened here must not keep the rest of his memory from coming back. */
    @Test fun unreadableProviderStorageDoesNotStopTheRestoreOfTheOtherSections() {
        val settings = object : BackupExtras.SettingsAccess {
            override fun read(store: String, key: String): Any? = null
            override fun writeIfAbsent(store: String, key: String, value: Any) = true
        }
        val source = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            private var data = ""
            override fun read() = data
            override fun write(value: String) { data = value }
        })
        source.add(checkNotNull(BackupModel.of("One", "https://one.example/v1", "m", "1", "2")),
            "test-only-secret", true)
        val from = BackupExtras.Stores.of(folder.newFolder("from"), settings, source)
        val day = LocalDate.parse("2026-12-01")
        from.usage.mergeDays(mapOf(day to UsageLedger.Day(3, 100, 10, 50)))
        val parsed = checkNotNull(BackupExtras.parse(BackupExtras.export(from)))
        assertEquals("the backup itself is sound", 1, parsed.usage.size)
        val broken = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            override fun read(): String = error("encrypted provider registry unavailable")
            override fun write(value: String) = error("must never reset or write")
        })
        val here = BackupExtras.Stores.of(folder.newFolder("to"), settings, broken)
        runCatching { BackupExtras.restore(here, parsed) }
        assertTrue("usage of that day is back", here.usage.day(day) != null)
    }
}
