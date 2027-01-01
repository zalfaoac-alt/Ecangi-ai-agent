package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GPT G7-01, Dot D7-01: a limit the owner set, from his message to the tool, in the real app. The same request and the
 * same tool, and only the answer of the separate reading differs. The address is the phone itself, so nothing goes out.
 */
@RunWith(AndroidJUnit4::class)
class OwnerLimitDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val words = "Add up 12 and 30 for me, and please stay off the internet."

    /** What the tool gave back to the mind when the reading of his limits answered [reading]. */
    private fun outcome(reading: String): String = runBlocking {
        val before = ModelProviderFactory.modelOverride
        val local = StrictLocal.on()
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val tag = UUID.randomUUID().toString()
        val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "limit-$tag.json")), MemoryStore(File(app.cacheDir, "limit-trash-$tag.json")))
        try {
            StrictLocal.set(app, false)
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val first = messages.optJSONObject(0)?.optString("content").orEmpty()
                    if ("limits HOW the assistant may work" in first) return ModelTurn(reading).also { asked += first }
                    noLimits(messages)?.let { return it }
                    val last = messages.getJSONObject(messages.length() - 1)
                    if (last.optString("role") == "tool") { asked += "TOOL " + last.optString("content"); return ModelTurn("42") }
                    return if (asked.none { it.startsWith("TOOL") } && tools.length() > 0) ModelTurn(null, toolCalls = listOf(
                        NativeToolCall("limit-page", "read_web_page", """{"url":"https://127.0.0.1/"}""")), finishReason = "tool_calls")
                    else ModelTurn("42")
                }
            } }
            ChatTurn.run(app, memory, object : ToolAuthorization {
                override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = false
            }, words, emptyList())
        } finally {
            ModelProviderFactory.modelOverride = before
            StrictLocal.set(app, local)
        }
        assertEquals("his limits are read once", 1, asked.count { !it.startsWith("TOOL") })
        asked.first { it.startsWith("TOOL") }
    }

    private fun limit(kind: String, quote: String) = JSONObject().put("limits", JSONArray().put(
        JSONObject().put("kind", kind).put("his_words", quote))).toString()

    @Test fun onlyALimitHeReallyWroteStopsTheTool() {
        val stopped = "OUTSIDE_EVIDENCE_SCOPE"
        assertTrue("his own words hold", stopped in outcome(limit("no_web", "stay off the internet")))
        listOf("invented words" to limit("no_web", "never open any page"), "an unknown kind" to limit("no_fun", "stay off the internet"),
            "a cut answer" to """{"limits":[{"kind":"no_web","his_""", "no answer" to "").forEach { (what, reading) ->
            val got = outcome(reading)
            assertTrue("$what changes nothing: $got", stopped !in got)
        }
    }
}
