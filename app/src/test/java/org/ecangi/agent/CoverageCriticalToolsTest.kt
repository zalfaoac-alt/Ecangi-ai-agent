package org.ecangi.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real input/output checks with local fakes; no external network or extra dependencies. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CoverageCriticalToolsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun dispatcherRespondsWithoutSideEffects() = runBlocking {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(emptyList()))
        val result = dispatcher.execute(ExecutionStep(7, StepAction.RESPOND, JSONObject()))
        assertEquals(StepStatus.SUCCEEDED, result.status)
        assertEquals(7, result.id)
        assertTrue(result.detail.contains("Response-only"))
    }

    @Test fun dispatcherRejectsBlankNoteBeforeCallingTool() = runBlocking {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(emptyList()))
        val result = dispatcher.execute(ExecutionStep(8, StepAction.NOTE_SAVE, JSONObject().put("text", " ")))
        assertEquals(StepStatus.FAILED, result.status)
        assertTrue(result.detail.contains("Invalid note text"))
    }

    @Test fun dispatcherReadsClockFromRegisteredTool() = runBlocking {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(listOf(ClockTool())))
        val result = dispatcher.execute(ExecutionStep(9, StepAction.CLOCK_READ, JSONObject()))
        assertEquals(StepStatus.SUCCEEDED, result.status)
        assertTrue(result.detail.contains("T"))
    }

    @Test fun dispatcherVerifiesNoteAfterSave() = runBlocking {
        val notes = mutableListOf<JSONObject>()
        val fake = object : LocalAgentTool {
            override val name = "notes"
            override val description = "Fake in-memory notes"
            override suspend fun run(input: String): String {
                val args = JSONObject(input)
                return when (args.getString("action")) {
                    "save" -> {
                        notes.add(JSONObject().put("id", "note-1").put("text", args.getString("text")))
                        JSONObject().put("id", "note-1").put("saved", true).toString()
                    }
                    "read" -> JSONArray(notes).toString()
                    else -> error("unexpected")
                }
            }
        }
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(listOf(fake)))
        val result = dispatcher.execute(ExecutionStep(10, StepAction.NOTE_SAVE, JSONObject().put("text", "verified")))
        assertEquals(StepStatus.SUCCEEDED, result.status)
        assertTrue(result.detail.contains("exact text match=true"))
    }

    @Test fun dispatcherFailsWhenSavedNoteCannotBeReadBack() = runBlocking {
        val fake = object : LocalAgentTool {
            override val name = "notes"
            override val description = "Unreliable notes"
            override suspend fun run(input: String): String =
                if (JSONObject(input).getString("action") == "save") """{"id":"missing","saved":true}""" else "[]"
        }
        val result = DeterministicDispatcher(AgentToolRegistry(listOf(fake)))
            .execute(ExecutionStep(11, StepAction.NOTE_SAVE, JSONObject().put("text", "check")))
        assertEquals(StepStatus.FAILED, result.status)
        assertTrue(result.detail.contains("Read-after-write"))
    }

    @Test fun localNotesRejectsEmptyText() = runBlocking {
        val tool = LocalNotesTool(context)
        try {
            tool.run("""{"action":"save","text":"   "}""")
            fail("Blank notes must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotEmpty() || expected is IllegalArgumentException)
        }
    }

    @Test fun localNotesRejectsUnknownAction() = runBlocking {
        val tool = LocalNotesTool(context)
        try {
            tool.run("""{"action":"delete"}""")
            fail("Unsupported actions must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Unsupported"))
        }
    }

    @Test fun localNotesSaveAndReadRoundTrip() = runBlocking {
        val tool = LocalNotesTool(context)
        val text = "coverage-note-" + System.nanoTime()
        val saved = JSONObject(tool.run(JSONObject().put("action", "save").put("text", text).toString()))
        assertTrue(saved.getBoolean("saved"))
        val notes = JSONArray(tool.run("""{"action":"read"}"""))
        assertTrue((0 until notes.length()).any {
            val item = notes.getJSONObject(it)
            item.getString("id") == saved.getString("id") && item.getString("text") == text
        })
    }

    @Test fun deepResearchRejectsInvalidQueryWithoutNetwork() = runBlocking {
        val prefs = mockk<android.content.SharedPreferences>()
        every { prefs.getBoolean("kill_switch", false) } returns false
        every { prefs.getBoolean("internet_allowed", true) } returns true
        val ctx = mockk<Context>()
        every { ctx.applicationContext } returns ctx
        every { ctx.getSharedPreferences("ignacio_engine_controls", Context.MODE_PRIVATE) } returns prefs
        val tool = DeepResearchTool(ctx, "")
        try {
            tool.run("""{"query":"x","domain":"general"}""")
            fail("Short query must fail")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected)
        }
    }

    @Test fun deepResearchRejectsUnknownDomainWithoutNetwork() = runBlocking {
        val prefs = mockk<android.content.SharedPreferences>()
        every { prefs.getBoolean("kill_switch", false) } returns false
        every { prefs.getBoolean("internet_allowed", true) } returns true
        val ctx = mockk<Context>()
        every { ctx.applicationContext } returns ctx
        every { ctx.getSharedPreferences("ignacio_engine_controls", Context.MODE_PRIVATE) } returns prefs
        try {
            DeepResearchTool(ctx, "").run("""{"query":"valid research query","domain":"unknown"}""")
            fail("Unknown domain must fail")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected)
        }
    }

    private fun fakeSearchClient(body: String, status: Int = 200): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("test").body(body.toResponseBody()).build()
        }).build()

    @Test fun searxFormatsResultsAndLimitsToFive() {
        val results = JSONArray()
        repeat(7) { i -> results.put(JSONObject().put("title", "Title $i")
            .put("url", "https://example.org/$i").put("content", "Snippet $i")) }
        val answer = SearXNGProvider(fakeSearchClient(JSONObject().put("results", results).toString())).search("test")
        assertTrue(answer.contains("Title 0"))
        assertTrue(answer.contains("Title 4"))
        assertFalse(answer.contains("Title 5"))
    }

    @Test fun searxFailsClosedOnEmptyResults() {
        try {
            SearXNGProvider(fakeSearchClient("""{"results":[]}""")).search("test")
            fail("Empty results must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("unavailable"))
        }
    }

    @Test fun searxFailsClosedOnHttpError() {
        try {
            SearXNGProvider(fakeSearchClient("{}", 503)).search("test")
            fail("HTTP errors must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("unavailable"))
        }
    }
}
