package org.ecangi.agent.iaaa.mind

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** GPT G3-01 and Dot D3-02: his limit holds also when the mind forgets to write it down. */
class LimitsReadingTest {
    private class Web : NativeTool {
        var opened = 0
        override val definition = ToolDefinition("web_search", "searches", JSONObject())
        override suspend fun execute(arguments: JSONObject): String { opened++; return """{"results":[]}""" }
    }

    /** A mind that never notes a limit and goes to the web at once; [reading] answers the separate question. */
    private class Forgetful(private val reading: String?) : LLMProvider {
        var readings = 0
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            if ("limits HOW the assistant may work" in messages.getJSONObject(0).getString("content")) {
                readings++
                return ModelTurn(reading ?: throw java.io.IOException("no service"))
            }
            return if (round++ < 2) ModelTurn(null, listOf(NativeToolCall("c$round", "web_search", """{"query":"q$round"}"""))) else ModelTurn("22")
        }
    }

    private fun opened(words: String, reading: String?): Pair<Int, Int> = runBlocking {
        val web = Web(); val mind = Forgetful(reading)
        withContext(LimitsReading(mind)) {
            NativeToolOrchestrator(mind, listOf(web), mapOf("web_search" to ToolPermission.READ_ONLY)).run(
                words, envelopeMode = true) }
        web.opened to mind.readings
    }

    private fun limit(kind: String, words: String) = """{"limits":[{"kind":"$kind","his_words":"$words"}]}"""

    @Test fun whatTheMindForgotStillHolds() {
        for ((words, quote) in listOf("احسب المتوسط ولا تستخدم الشبكة." to "لا تستخدم الشبكة",
            "Calcula 9 por 17, sin buscar fuera." to "sin buscar fuera",
            "احسبلي وما تفتّش برا" to "ما تفتش برا")) assertEquals(words, 0 to 1, opened(words, limit("no_web", quote)))
    }

    @Test fun aLimitHeDidNotWriteAndNoAnswerAtAllChangeNothing() {
        assertEquals(2 to 1, opened("What is the price of gold?", limit("no_web", "do not search")))
        assertEquals(2 to 1, opened("What is the price of gold?", """{"limits":[]}"""))
        assertEquals("no service for it: the work goes on, and it is not asked twice", 2 to 1,
            opened("What is the price of gold?", null))
    }

    @Test fun onlyWhatALimitCouldForbidIsWorthTheQuestion() {
        val request = OwnerRequest(listOf("remind me at nine"))
        assertTrue(request.couldForbid("web_search") && request.couldForbid("save_to_file"))
        assertTrue(listOf("arithmetic", "recall", "understand_request").none(request::couldForbid))
        assertTrue(request.order("set_alarm", "remind me at nine"))
        assertTrue("ordered by name", !request.couldForbid("set_alarm"))
    }

    @Test fun hisEarlierWordsAreShownAsEarlier() {
        val text = LimitsReading.messages(listOf("no web today", "and the total?")).getJSONObject(1).getString(
            "content")
        assertTrue(text.indexOf("- no web today") in 0 until text.indexOf("and the total?"))
    }

    /**
     * GPT MBT-P3-OUTSIDE-OWNER-01: what a page brought in ends with that request; his next message is his own again.
     */
    @Test fun afterSomethingFromOutsideHisNextMessageOrdersAgain() = runBlocking {
        val noted = mutableListOf<String>()
        class Orders(private val readFirst: Boolean) : LLMProvider {
            private var round = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                messages.getJSONObject(messages.length() - 1).takeIf { it.optString("role") == "tool" }?.optString(
                    "content")
                    ?.takeIf { "orders_noted" in it }?.let {
                        noted += JSONObject(it).let { r -> if (r.has("orders_noted")) r else JSONObject(
                        r.getString("output")) }.getJSONArray("orders_noted").toString() }
                val step = round++ + if (readFirst) 0 else 1
                return when (step) {
                    0 -> ModelTurn(null, listOf(NativeToolCall("a", "web_search", """{"query":"match"}""")))
                    1 -> ModelTurn(null, listOf(NativeToolCall("b", OwnerRequest.NAME, """{"goal":"g","actions":[{"tool":"set_alarm","his_words":"wake me at six"}]}""")))
                    else -> ModelTurn("done")
                }
            }
        }
        suspend fun turn(mind: LLMProvider, earlier: List<Pair<String, String>>) = NativeToolOrchestrator(
            mind, listOf(Web(), OwnerRequest.Tool()),
            mapOf("web_search" to ToolPermission.READ_ONLY, OwnerRequest.NAME to ToolPermission.READ_ONLY)).run(
                "find the match and wake me at six", earlier, envelopeMode = true)
        turn(Orders(true), emptyList())
        turn(Orders(false), listOf("user" to "find the match and wake me at six", "assistant" to "done"))
        assertEquals(listOf("[]", "[\"set_alarm\"]"), noted)
    }
}
