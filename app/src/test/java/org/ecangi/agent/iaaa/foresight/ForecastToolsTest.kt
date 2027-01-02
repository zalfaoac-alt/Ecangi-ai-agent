package org.ecangi.agent.iaaa.foresight

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ForecastToolsTest {
    @get:Rule val temp = TemporaryFolder()
    private val store by lazy { ForecastStore(File(temp.root, ForecastStore.FILE_NAME)) }
    private var planned = 0
    private var chance = "70"
    private val mind = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn("""{"chance":$chance,"why":"w"}""")
    }
    private fun run(name: String, arguments: String): JSONObject = runBlocking {
        JSONObject(ForecastTools({ store }, { mind }, { planned++ }).all.first { it.definition.name == name }.execute(
            JSONObject(arguments)))
    }
    private val good = """{"question":"Will it pass?","yes_when":"the law is published","due":"2999-01-01","facts":"f","reasons_for":["a"]}"""

    @Test fun aForecastIsWrittenDownWithItsDayAndItsSides() {
        val made = run(ForecastTools.MAKE, good)
        assertEquals(70, made.getInt("chance_percent"))
        assertEquals(3, made.getJSONArray("separate_views").length())
        assertEquals(1, planned)
        assertEquals("Will it pass?", store.all().single().question)
        assertTrue(made.getJSONObject("accuracy").has("note"))
    }

    @Test fun newFactsChangeItAndItsPastStays() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        chance = "20"
        val changed = run(ForecastTools.MAKE, """{"id":"$id","facts":"new"}""")
        assertEquals(20, changed.getInt("chance_percent"))
        assertTrue(changed.getJSONArray("earlier").getString(0).endsWith("70%"))
        assertEquals("the law is published", store.all().single().yesWhen)
    }

    @Test fun whatCannotBeDecidedOrWasNotEstimatedIsNotWrittenDown() {
        listOf("""{"question":"q","due":"2999-01-01","facts":""}""", """{"question":"q","yes_when":"y","due":"2001-01-01","facts":""}""",
            """{"question":"q","yes_when":"y","due":"soon","facts":""}""", """{"id":"none","facts":""}""").forEach {
            assertTrue(it, run(ForecastTools.MAKE, it).toString().contains("INVALID_ARGUMENT"))
        }
        chance = "\"?\""
        assertTrue(run(ForecastTools.MAKE, good).toString().contains("UNAVAILABLE"))
        assertEquals(emptyList<Forecast>(), store.all())
    }

    private var verdicts = listOf<String>()
    private val readers = mutableListOf<String>()
    private val reader = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            readers += messages.toString()
            return ModelTurn(verdicts[(readers.size - 1) % verdicts.size])
        }
    }
    private fun verdict(yes: Boolean, evidence: String, decided: Boolean = true) =
        JSONObject().put("decided", decided).put("yes", yes).put("evidence", evidence).put("words", "w").toString()
    private fun settle(id: String, happened: Boolean, proof: String, request: OwnerRequest? = null): JSONObject =
        runBlocking {
        val tool = ForecastTools({ store }, { reader }, { planned++ }).all.first {
            it.definition.name == ForecastTools.SETTLE }
        val arguments = JSONObject().put("id", id).put("happened", happened).put("proof", proof)
        JSONObject(if (request == null) tool.execute(arguments) else withContext(request) { tool.execute(arguments) })
    }
    private fun page(text: String) = ToolExecutionRecord("c", "read_web_page", true, JSONObject().put("text", text)
        .toString())

    /** GPT G6-02: a sentence that is neither his nor a source's settles nothing, and no reader is even asked. */
    @Test fun aSentenceOfTheMindItselfSettlesNothing() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        verdicts = listOf(verdict(true, "he said so"))
        val request = OwnerRequest(listOf("How is the weather?")).apply {
            saw(page("The bill is still being discussed in parliament.")) }
        assertTrue(run(ForecastTools.SETTLE, """{"id":"$id","happened":true}""").toString().contains("INVALID_ARGUMENT"))
        listOf(null, request).forEach { assertTrue(settle(id, true, "he said so", it).toString().contains(
            "INVALID_ARGUMENT")) }
        assertEquals(0, readers.size)
        assertEquals(Forecast.End.OPEN, store.get(id)!!.end)
    }

    /**
     * Words that exist but speak of something else, of the opposite, or that nobody could read again, settle nothing.
     */
    @Test fun wordsThatDoNotShowTheOutcomeSettleNothing() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        val text = "The bill is still being discussed in parliament."
        val request = OwnerRequest(listOf("It will surely pass, I hope")).apply { saw(page(text)) }
        listOf(listOf(verdict(false, "", decided = false)), listOf(verdict(false, text)),
            listOf(verdict(true, text), verdict(false, text)),
            listOf("no answer"), listOf(verdict(true, "a passage that stands nowhere"))).forEach {
            verdicts = it
            assertTrue(it.toString(), settle(id, true, text, request).toString().contains("INVALID_ARGUMENT"))
            if (it.size == 1) assertTrue(it.toString(), settle(id, true, "It will surely pass", request).toString()
                .contains("INVALID_ARGUMENT"))
        }
        assertEquals(Forecast.End.OPEN, store.get(id)!!.end)
    }

    @Test fun aSourceReadNowSettlesItAndOnlyHisWordChangesThat() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        val passage = "The law was published in the gazette."
        // Far beyond what a reader is shown of a long page: the passage is still what it sees.
        val request = OwnerRequest(listOf("No, it was never published")).apply {
            saw(page("x ".repeat(40_000) + passage)) }
        verdicts = listOf(verdict(true, passage))
        assertEquals("yes", settle(id, true, passage, request).getString("outcome"))
        assertEquals(2, readers.size)
        assertTrue(readers.all { passage in it })
        assertEquals(Forecast.SOURCE, store.get(id)!!.shownBy)
        assertTrue(settle(id, false, passage, request).toString().contains("already decided"))

        verdicts = listOf(verdict(false, "never published"))
        assertEquals("no", settle(id, false, "it was never published", request).getString("outcome"))
        assertEquals(3, readers.size)
        assertEquals(Forecast.OWNER, store.get(id)!!.shownBy)
        assertEquals(store.all(), ForecastStore(File(temp.root, ForecastStore.FILE_NAME)).all())
        assertTrue(run(ForecastTools.MAKE, """{"id":"$id","facts":"new"}""").toString().contains("INVALID_ARGUMENT"))
        assertEquals(1, run(ForecastTools.LIST, "{}").getJSONObject("accuracy").getInt("decided"))
    }

    /** The witness of +16, back under its name (gate P05): since G6-02 "his word" must really be his. */
    @Test fun hisWordSettlesItAndADecidedOneIsNotRewritten() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        assertTrue(run(ForecastTools.SETTLE, """{"id":"$id","happened":true}""").toString().contains("INVALID_ARGUMENT"))
        verdicts = listOf(verdict(true, "the law was published"))
        val his = OwnerRequest(listOf("Yes, the law was published yesterday."))
        assertEquals("yes", settle(id, true, "the law was published", his).getString("outcome"))
        assertEquals(Forecast.OWNER, store.get(id)!!.shownBy)
        assertTrue(run(ForecastTools.MAKE, """{"id":"$id","facts":"new"}""").toString().contains("INVALID_ARGUMENT"))
        assertEquals(1, run(ForecastTools.LIST, "{}").getJSONObject("accuracy").getInt("decided"))
    }

    /** Dot D6-01. */
    @Test fun aViewThatDidNotComeBackIsSaid() {
        var asked = 0
        val some = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(if ("outside view" in messages.toString()) "no" else """{"chance":40,"why":"w"}""").also { asked++ }
        }
        val made = runBlocking { JSONObject(ForecastTools({ store }, { some }, {}).all.first().execute(
            JSONObject(good))) }
        assertTrue(made.getString("views_missing").startsWith("1 of 3"))
        assertEquals(2, made.getJSONArray("separate_views").length())
        assertEquals(listOf(0.4, 0.4), store.all().single().estimates)
        assertFalse(run(ForecastTools.MAKE, good).has("views_missing"))
    }

    /** Dot D6-02: an earlier chance is never measured against another question. */
    @Test fun aForecastKeepsItsQuestionAndItsDay() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        listOf(""""question":"Will it fail?"""", """"yes_when":"it is discussed"""", """"due":"2999-02-01"""").forEach {
            assertTrue(it, run(ForecastTools.MAKE, """{"id":"$id",$it,"facts":"new"}""").toString().contains("INVALID_ARGUMENT"))
        }
        assertEquals(emptyList<Forecast.Said>(), store.all().single().earlier)
        assertEquals(70, run(ForecastTools.MAKE, good.replace("{\"question\"", "{\"id\":\"$id\",\"question\"")).getInt(
            "chance_percent"))
    }

    /** GPT G6-01: the day he named stays that day wherever the phone is, and is shown as he named it. */
    @Test fun theDayIsTheOneThatWasNamedWhereverThePhoneIs() {
        val before = java.util.TimeZone.getDefault()
        try {
            for (home in listOf("Asia/Beirut", "UTC", "America/New_York")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(home))
                val made = run(ForecastTools.MAKE, good.replace("2999-01-01", "2999-03-31"))
                assertEquals("2999-03-31 ($home)", made.getString("due"))
                val end = java.time.LocalDate.of(2999, 4, 1).atStartOfDay(java.time.ZoneId.of(home)).toInstant()
                    .toEpochMilli()
                assertEquals(end, store.get(made.getString("id"))!!.due)
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Auckland"))
                val later = run(ForecastTools.MAKE, """{"id":"${made.getString("id")}","due":"2999-03-31","facts":"new"}""")
                assertEquals("2999-03-31 ($home)", later.getString("due"))
                assertEquals(end, store.get(made.getString("id"))!!.due)
            }
            val there = run(ForecastTools.MAKE, good.replace("\"2999-01-01\"",
                "\"2999-03-31T17:00\",\"zone\":\"America/New_York\""))
            assertEquals("2999-03-31 17:00 (America/New_York)", there.getString("due"))
            assertTrue(run(ForecastTools.MAKE, good.replace("\"2999-01-01\"", "\"2999-03-31\",\"zone\":\"Nowhere\""))
                .toString().contains("INVALID_ARGUMENT"))
            assertEquals(store.all(), ForecastStore(File(temp.root, ForecastStore.FILE_NAME)).all())
        } finally { java.util.TimeZone.setDefault(before) }
    }
}
