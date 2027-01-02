package org.ecangi.agent.iaaa.foresight

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatIfTest {
    private fun run(name: String, arguments: JSONObject) = runBlocking {
        JSONObject(WhatIf.all.first { it.definition.name == name }.execute(arguments)) }

    @Test fun twoOffersAreComparedAndTheTurningPointIsGiven() {
        val asked = JSONObject("""{"quantities":[{"name":"salary","base":0},{"name":"hours","base":0},
            {"name":"worth","base":0,"causes":{"salary":1,"hours":-10}}],"outcome":"worth",
            "scenarios":{"A":{"salary":1000,"hours":40},"B":{"salary":1400,"hours":70}},"actual":{"salary":900,"hours":40,"worth":520}}""")
        val out = run(WhatIf.SCENARIOS, asked)
        assertEquals("B", out.getJSONArray("ranked").getJSONObject(0).getString("scenario"))
        val turns = out.getJSONArray("turning_points").let { t -> (0 until t.length()).map(t::getJSONObject) }
        assertEquals(-13.3333, turns.first { it.getString("assumption").startsWith("hours") }.getDouble(
            "choice_turns_at"), 1e-3)
        assertEquals(turns.size, out.getInt("turning_points_in_all"))
        assertEquals(620.0, out.getJSONObject("would_have_been").getJSONObject("A").getDouble("worth"), 1e-9)
    }

    @Test fun whatDoesNotFitIsSaidNotGuessed() {
        listOf("""{"quantities":[{"name":"a","base":1}],"outcome":"b","scenarios":{"x":{"a":1}}}""", """{"outcome":"b"}""")
            .forEach { assertTrue(it, run(WhatIf.SCENARIOS, JSONObject(it)).toString().contains("INVALID_ARGUMENT")) }
        assertTrue(run(WhatIf.PATTERNS, JSONObject("""{"columns":{"a":[1,2],"b":[1,2]}}""")).toString().contains("INVALID_ARGUMENT"))
    }

    @Test fun whatMovesTogetherIsFound() {
        val x = List(60) { it.toDouble() }
        val out = run(WhatIf.PATTERNS, JSONObject().put("columns", JSONObject().put("ads", JSONArray(x))
            .put("sales", JSONArray(x.map { it * it }))))
        assertEquals("ads / sales", out.getJSONArray("seen_twice").getJSONObject(0).getString("between").split(" / ")
            .sorted().joinToString(" / "))
    }

    /** Dot M6-08: five turning points are shown, and how many there are in all. */
    @Test fun fiveTurningPointsAreShownAndTheRestIsCounted() {
        val names = listOf("a", "b", "c", "d", "e", "g")
        val out = run(WhatIf.SCENARIOS, JSONObject().put("outcome", "worth")
            .put("quantities", JSONArray(names.map { JSONObject().put("name", it).put("base", 0) } +
            JSONObject().put("name", "worth").put("base", 0).put("causes", JSONObject(names.associateWith { 1 }))))
            .put("scenarios", JSONObject().put("A", JSONObject(names.associateWith { 1 })).put(
                "B", JSONObject(names.associateWith { 2 }))))
        assertEquals(5, out.getJSONArray("turning_points").length())
        assertEquals(6, out.getInt("turning_points_in_all"))
    }

    /** Dot M6-09: four places after the point. */
    @Test fun aThirdIsGivenWithFourPlaces() {
        val out = run(WhatIf.SCENARIOS, JSONObject("""{"quantities":[{"name":"n","base":0},{"name":"part","base":0,"causes":{"n":0.33333333}}],
            "outcome":"part","scenarios":{"one":{"n":1}}}"""))
        assertEquals(0.3333, out.getJSONArray("ranked").getJSONObject(0).getDouble("part"), 1e-9)
    }
}
