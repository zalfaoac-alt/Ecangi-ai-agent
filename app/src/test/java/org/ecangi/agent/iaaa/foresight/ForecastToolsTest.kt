package org.ecangi.agent.iaaa.foresight

import java.io.File
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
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
        JSONObject(ForecastTools({ store }, { mind }, { planned++ }).all.first { it.definition.name == name }.execute(JSONObject(arguments)))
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

    @Test fun hisWordSettlesItAndADecidedOneIsNotRewritten() {
        val id = run(ForecastTools.MAKE, good).getString("id")
        assertTrue(run(ForecastTools.SETTLE, """{"id":"$id","happened":true}""").toString().contains("INVALID_ARGUMENT"))
        assertEquals("yes", run(ForecastTools.SETTLE, """{"id":"$id","happened":true,"proof":"he said so"}""").getString("outcome"))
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
        val made = runBlocking { JSONObject(ForecastTools({ store }, { some }, {}).all.first().execute(JSONObject(good))) }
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
        assertEquals(70, run(ForecastTools.MAKE, good.replace("{\"question\"", "{\"id\":\"$id\",\"question\"")).getInt("chance_percent"))
    }
}
