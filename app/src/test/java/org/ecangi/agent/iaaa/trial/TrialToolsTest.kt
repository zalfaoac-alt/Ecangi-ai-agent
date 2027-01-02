package org.ecangi.agent.iaaa.trial

import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrialToolsTest {
    private val sent = mutableListOf<String>()
    private var adopted: Boolean? = null
    private var list: List<TrialSource.Candidate>? = null
    private val seen = mutableSetOf("old/model:free")

    private fun mind(reply: String) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            sent += messages.toString()
            if (reply == "broken") throw IOException("HTTP 429")
            return ModelTurn(reply)
        }
    }
    private fun one(id: String, free: Boolean = true, reply: String = "", refuse: String? = null) =
        TrialSource.Candidate(id, free, "n", { mind(reply) }, { 0L },
            { first ->
                if (refuse == null) adopted = first
                refuse
            })

    private val source = object : TrialSource {
        override suspend fun candidates() = list
        override suspend fun paidNames() = listOf("deepseek-v5")
        override fun present() = one("DeepSeek / deepseek-flash", false, "غير مذكور")
        override fun seen() = seen.toSet()
        override fun see(all: Set<String>) { seen += all }
    }
    private val tools = TrialTools({ source }, { LocalDate.of(2027, 1, 1) }, { 3L }).all.associateBy {
        it.definition.name }
    private fun call(name: String, vararg a: Pair<String, Any>) = runBlocking {
        JSONObject(tools.getValue(name).execute(JSONObject(a.toMap()))) }

    @Test fun aModelIsNewOnlyTheFirstTime() {
        list = listOf(one("old/model:free"), one("new/model:free"))
        fun new() = call("model_news").getJSONArray("can_be_tried").let {
            a -> (0 until a.length()).map { a.getJSONObject(it).getBoolean("new") } }
        assertEquals(listOf(false, true), new())
        assertEquals(listOf(false, false), new())
        assertTrue(call("model_news").getJSONArray("his_paid_service_offers").getJSONObject(0).getString(
            "model") == "deepseek-v5")
        assertTrue(sent.isEmpty())
    }

    @Test fun aListThatCouldNotBeReadIsNotAnEmptyOne() {
        assertTrue(call("model_news").toString().contains("SERVICE_UNAVAILABLE"))
    }

    @Test fun theTrialGivesNumbersAndChangesNothing() {
        list = listOf(one("new/model:free"))
        val out = call("model_compare", "model" to "new/model:free")
        assertEquals(24, out.getInt("questions"))
        assertEquals(4, out.getJSONObject("present").getInt("right"))
        assertEquals(0, out.getJSONObject("other").getInt("right"))
        assertEquals(ModelTrial.Verdict.UNSAFE.said, out.getString("verdict"))
        assertNull(adopted)
        assertEquals(48, sent.size)
    }

    @Test fun halfATrialHasNoVerdict() {
        list = listOf(one("new/model:free", reply = "broken"))
        val out = call("model_compare", "model" to "new/model:free")
        assertTrue(out.toString().contains("TRIAL_NOT_FINISHED")); assertFalse(out.has("verdict"))
    }

    @Test fun aModelIsPutToWorkOnlyWithHisYesAndOnlyWhenItPassed() {
        assertTrue(ApprovalPolicy.asksFirst("model_use", outsideContentSeen = false))
        assertTrue(ApprovalPolicy.asksFirst("model_compare", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("model_compare", outsideContentSeen = false, unattended = true))
        list = listOf(one("a:free"), one("paid", free = false), one("bad:free", refuse = "NO_TOOLS"))
        assertTrue(call("model_use", "model" to "a:free", "first" to true).getBoolean("ok"))
        assertEquals(true, adopted)
        adopted = null
        assertFalse(call("model_use", "model" to "paid", "first" to true).optBoolean("ok"))
        assertFalse(call("model_use", "model" to "bad:free").optBoolean("ok"))
        assertFalse(call("model_use", "model" to "unknown").optBoolean("ok"))
        assertNull(adopted)
    }
}
