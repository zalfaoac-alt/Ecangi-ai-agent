package org.ecangi.agent.iaaa.foresight

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.library.LibraryFixture
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastMindTest {
    private fun says(vararg replies: String) = object : LLMProvider {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked += messages.toString(); return ModelTurn(replies[(asked.size - 1) % replies.size])
        }
    }
    private val forecast = Forecast("a", "Will an inverter cost 900 dollars?", "the shop asks 900", 0.37, 1, 100)

    @Test fun theSameFactsAreWeighedFromThreeSidesThatDoNotSeeEachOther() = runBlocking {
        val mind = says("""{"chance":20,"why":"a"}""", """{"chance":80,"why":"b"}""", "broken")
        val found = ForecastMind.estimates(mind, ForecastMind.Asked("q", "yes", "2999-03-31 (UTC)", "THE FACTS"), 1)
        assertEquals(listOf(0.2, 0.8), found.map { it.chance }.sorted())
        assertEquals(3, mind.asked.toSet().size)
        assertTrue(mind.asked.all { "THE FACTS" in it && "\\\"a\\\"" !in it })
        assertEquals(emptyList<Any>(), ForecastMind.estimates(says("""{"chance":120}"""), ForecastMind.Asked("q", "yes", "2999-03-31 (UTC)", ""), 1))
    }

    private fun judged(reply: String, answer: AgentAnswer = AgentAnswer("x", listOf(LibraryFixture.read()), 1)) =
        runBlocking { says(reply).let { it to ForecastMind.judge(it, forecast, answer, "found") } }

    @Test fun theDayIsDecidedOnlyByWordsThatStandInWhatWasRead() {
        val (mind, seen) = judged("""{"decided":true,"yes":true,"evidence":"An inverter costs 900 dollars","words":"It does."}""")
        assertEquals(ForecastMind.Outcome(true, "An inverter costs 900 dollars", "It does."), seen)
        assertFalse("the chance must not pull the verdict", mind.asked.any { "37" in it })
        assertEquals("two readers, asked differently", 2, mind.asked.toSet().size)
        assertNull(judged("""{"decided":true,"yes":true,"evidence":"An inverter costs 300 dollars"}""").second)
        assertNull(judged("""{"decided":false,"yes":true,"evidence":"An inverter costs 900 dollars"}""").second)
        assertNull(judged("""{"decided":true,"evidence":"An inverter costs 900 dollars"}""").second)
        assertNull(judged("""{"decided":true,"yes":true,"evidence":"An inverter costs 900 dollars"}""", AgentAnswer("from memory", emptyList(), 1)).second)
    }

    /** Dot D6-03. */
    @Test fun twoReadersWhoDisagreeDecideNothing() {
        fun says(yes: Boolean, decided: Boolean = true) = """{"decided":$decided,"yes":$yes,"evidence":"An inverter costs 900 dollars"}"""
        val answer = AgentAnswer("x", listOf(LibraryFixture.read()), 1)
        fun both(a: String, b: String) = runBlocking { ForecastMind.judge(says(a, b), forecast, answer, "found") }
        assertNotNull(both(says(true), says(true)))
        assertNull(both(says(true), says(false)))
        assertNull(both(says(true), says(true, decided = false)))
        assertNull(both("not there", says(true)))
    }

    /** Dot M6-12, M6-13. */
    @Test fun theReasonKeepsItsLinesAndTheMaterialReachesAsFarAsItSays() = runBlocking {
        assertEquals("a\nb", ForecastMind.estimates(says("""{"chance":20,"why":"a\nb"}"""), ForecastMind.Asked("q", "yes", "2999-03-31 (UTC)", ""), 1).first().why)
        fun seen(size: Int) = judged("{}", AgentAnswer("x", listOf(LibraryFixture.record("read_web_page",
            org.json.JSONObject().put("text", "ok ".repeat(size).take(size - 2) + "ZQ"))), 1)).first.asked.first()
        assertTrue("ZQ" in seen(24_000))
        assertTrue(seen(24_001).let { "Z" in it && "ZQ" !in it })
    }
}
