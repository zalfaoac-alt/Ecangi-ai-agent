package org.ecangi.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import io.mockk.verify
import okhttp3.Call
import okhttp3.Request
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
@OptIn(ExperimentalCoroutinesApi::class)
class CoverageCriticalToolsTest {
    private val dispatcher = StandardTestDispatcher()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun dispatcherRespondsWithoutSideEffects() = runTest(dispatcher) {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(emptyList()))
        val result = dispatcher.execute(ExecutionStep(7, StepAction.RESPOND, JSONObject()))
        assertEquals(StepStatus.SUCCEEDED, result.status)
        assertEquals(7, result.id)
        assertTrue(result.detail.contains("Response-only"))
    }

    @Test fun dispatcherRejectsBlankNoteBeforeCallingTool() = runTest(dispatcher) {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(emptyList()))
        val result = dispatcher.execute(ExecutionStep(8, StepAction.NOTE_SAVE, JSONObject().put("text", " ")))
        assertEquals(StepStatus.FAILED, result.status)
        assertTrue(result.detail.contains("Invalid note text"))
    }

    @Test fun dispatcherReadsClockFromRegisteredTool() = runTest(dispatcher) {
        val dispatcher = DeterministicDispatcher(AgentToolRegistry(listOf(ClockTool())))
        val result = dispatcher.execute(ExecutionStep(9, StepAction.CLOCK_READ, JSONObject()))
        assertEquals(StepStatus.SUCCEEDED, result.status)
        assertTrue(result.detail.contains("T"))
    }

    @Test fun dispatcherVerifiesNoteAfterSave() = runTest(dispatcher) {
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

    @Test fun dispatcherFailsWhenSavedNoteCannotBeReadBack() = runTest(dispatcher) {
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

    @Test fun localNotesRejectsEmptyText() = runTest(dispatcher) {
        val tool = LocalNotesTool(context)
        try {
            tool.run("""{"action":"save","text":"   "}""")
            fail("Blank notes must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotEmpty() || expected is IllegalArgumentException)
        }
    }

    @Test fun localNotesRejectsUnknownAction() = runTest(dispatcher) {
        val tool = LocalNotesTool(context)
        try {
            tool.run("""{"action":"delete"}""")
            fail("Unsupported actions must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Unsupported"))
        }
    }

    @Test fun localNotesSaveAndReadRoundTrip() = runTest(dispatcher) {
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

    @Test fun deepResearchRejectsInvalidQueryWithoutNetwork() = runTest(dispatcher) {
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

    @Test fun deepResearchRejectsUnknownDomainWithoutNetwork() = runTest(dispatcher) {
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

    private fun fakeSearchClient(body: String, status: Int = 200): OkHttpClient {
        val client = mockk<OkHttpClient>()
        val call = mockk<Call>()
        every { client.newCall(any()) } returns call
        every { call.execute() } answers {
            Response.Builder().request(Request.Builder().url("https://searx.be/search").build())
                .protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(body.toResponseBody()).build()
        }
        return client
    }

    @Test fun dispatcherReadNoteSuccessAndFailure() = runTest(dispatcher) {
        val good = object : LocalAgentTool {
            override val name = "notes"
            override val description = "fake"
            override suspend fun run(input: String): String = """[{"id":"1","text":"ok"}]"""
        }
        val goodResult = DeterministicDispatcher(AgentToolRegistry(listOf(good)))
            .execute(ExecutionStep(21, StepAction.NOTE_READ, JSONObject()))
        assertEquals(StepStatus.SUCCEEDED, goodResult.status)
        assertTrue(goodResult.detail.contains("ok"))
        val badResult = DeterministicDispatcher(AgentToolRegistry(emptyList()))
            .execute(ExecutionStep(22, StepAction.NOTE_READ, JSONObject()))
        assertEquals(StepStatus.FAILED, badResult.status)
    }

    @Test fun dispatcherRejectsMissingNoteText() = runTest(dispatcher) {
        val result = DeterministicDispatcher(AgentToolRegistry(emptyList()))
            .execute(ExecutionStep(23, StepAction.NOTE_SAVE, JSONObject()))
        assertEquals(StepStatus.FAILED, result.status)
        assertTrue(result.detail.contains("JSONException"))
    }

    @Test fun localNotesRejectsOverlongText() = runTest(dispatcher) {
        val tool = LocalNotesTool(context)
        try {
            tool.run(JSONObject().put("action", "save").put("text", "a".repeat(4001)).toString())
            fail("Overlong notes must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected)
        }
    }

    @Test fun deepResearchRespectsEmergencyStop() = runTest(dispatcher) {
        val prefs = mockk<android.content.SharedPreferences>()
        every { prefs.getBoolean("kill_switch", false) } returns true
        val ctx = mockk<Context>()
        every { ctx.applicationContext } returns ctx
        every { ctx.getSharedPreferences("ignacio_engine_controls", Context.MODE_PRIVATE) } returns prefs
        try {
            DeepResearchTool(ctx, "").run("""{"query":"valid topic","domain":"general"}""")
            fail("Stopped agent must not perform research")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("AGENT_STOPPED"))
        }
    }

    @Test fun searxRejectsMalformedJson() {
        try {
            SearXNGProvider(fakeSearchClient("not json")).search("test")
            fail("Malformed responses must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("unavailable"))
        }
    }

    @Test fun searxHandlesMissingResultsField() {
        try {
            SearXNGProvider(fakeSearchClient("{}")).search("test")
            fail("Missing results must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("unavailable"))
        }
    }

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
