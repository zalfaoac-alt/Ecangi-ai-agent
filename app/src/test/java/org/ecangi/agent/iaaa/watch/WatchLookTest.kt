package org.ecangi.agent.iaaa.watch

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLookTest {
    private val watch = Watch("w", "gold per ounce", known = WatchState("2600 USD", 2600.0, "USD", 1))
    private val page = ToolExecutionRecord("1", "read_web_page", true,
        JSONObject().put("text", "Today gold trades at 2,650 dollars \"spot\" per ounce.").toString(),
            transportSuccess = true)
    private fun json(evidence: String = "gold trades at 2,650 dollars \"spot\"", found: Boolean = true) = JSONObject()
        .put("found", found)
        .put("state", "2650 USD").put("value", 2650).put("unit", "USD").put("evidence", evidence).put("changed", true)
        .put("tell", true).put("news", "Gold rose from 2600 to 2650.")
    private var asked: JSONArray? = null
    private fun judge(reply: String, vararg records: ToolExecutionRecord) = runBlocking {
        WatchLook.judge(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn(reply)
                .also { asked = messages }
        }, watch, AgentAnswer("a", records.toList(), 1), "reply")
    }

    @Test fun aChangeNeedsWordsThatWereReallyReadJustNow() {
        val look = checkNotNull(judge("```json\n" + json() + "\n```", page))
        assertEquals(2650.0, look.state.value)
        assertEquals("Gold rose from 2600 to 2650.", look.news)
        assertNull("words that stand nowhere", judge(json("gold trades at 2,700 dollars").toString(), page))
        assertNull(judge(json(found = false).toString(), page))
        assertNull(judge("no idea", page))
    }

    @Test fun anOldResearchOrHisMemoryIsNoLook() {
        val old = page.copy(name = "research_library")
        assertNull(judge(json().toString(), old))
        assertNull("nothing was read, so the model is not even asked", asked)
        assertNull(judge(json().toString(), page.copy(success = false)))
    }

    @Test fun theJudgeSeesTheLastStateAndHisWishAndOnlyOneSystemMessage() {
        judge(json().toString(), page)
        val user = JSONObject(asked!!.getJSONObject(1).getString("content"))
        assertEquals("2600 USD", user.getJSONObject("last_look").getString("words"))
        assertEquals("tell me about any change", user.getString("his_wish"))
        assertEquals(2, asked!!.length())
        assertTrue("2600 USD" in WatchLook.question(watch))
    }

    /** D2-09: a true quote beside a wrong figure is no proof of that figure. */
    @Test fun aFigureThatDoesNotStandInWhatWasReadIsNotBelieved() {
        assertNull("the value is another", judge(json().put("value", 2950).toString(), page))
        assertNull("the state says another", judge(json().put("state", "2950 USD").toString(), page))
        assertEquals(2650.0, judge(json().put("state", "٢٬٦٥٠ دولاراً").toString(), page)?.state?.value)
        val large = page.copy(output = JSONObject().put("text", "The fund holds 3.2 million dollars today.").toString())
        val said = json("The fund holds 3.2 million dollars").put("state", "3200000 USD").put("value", 3200000)
        assertEquals(3200000.0, judge(said.toString(), large)?.state?.value)
        val words = page.copy(output = JSONObject().put("text", "The post is still vacant this week.").toString())
        assertEquals("vacant", judge(json("The post is still vacant").put("state", "vacant")
            .put("value", JSONObject.NULL).toString(), words)?.state?.words)
    }
}
