package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.request
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.step
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestraViewsTest {
    private val seen = OrchestraFixtures.experience()
    private val views = OrchestraViews(seen)
    private val fine = mapOf("composio" to "OK")
    private fun pick(o: ToolOption) = ToolPicker.Pick(o, 0.9, false)
    private fun withSchema(o: ToolOption, chars: Int) = ToolOption(o.key, o.title, o.description,
        ToolAccess(o.origin, o.readiness, o.cost),
        ToolInput(o.call, JSONObject().put("type", "object").put("description", "s".repeat(chars))))

    @Test fun showsStatusTrackRecordAndSchemaOfTheBest() {
        seen.record("mcp:s/t", true, 10); seen.record("mcp:s/t", false, 10)
        val out = JSONObject(views.result(request(step("translate text")),
            ToolScout.Result(listOf(listOf(pick(option("mcp:s/t", "t")))), fine)))
        val row = out.getJSONArray("steps").getJSONObject(0); val best = row.getJSONArray("options").getJSONObject(0)
        assertTrue(out.getBoolean("success")); assertEquals("FOUND", row.getString("status"))
        assertEquals("1 of 2 worked", best.getString("track_record")); assertTrue(best.has("input_schema"))
        assertEquals("1.1", best.getString("ref"))
    }

    @Test fun warnsBeforeRunningWhenAChainCannotPassItsResult() {
        val app = listOf(pick(option("composio:A", "A"))); val open = listOf(pick(option("mcp:s/t", "t")))
        val r = request(step("read a sheet"), step("translate text", after = listOf(1)))
        fun first(p: List<ToolPicker.Pick>) = JSONObject(views.result(r, ToolScout.Result(listOf(p, open), fine)))
            .getJSONArray("steps").getJSONObject(0)
        assertTrue(first(app).has("chain_warning")); assertFalse(first(open).has("chain_warning"))
    }

    @Test fun failedSourcesAreNotCalledNothingFound() {
        val r = JSONObject(views.result(request(step("translate text")),
            ToolScout.Result(listOf(emptyList()), mapOf("composio" to "NETWORK"))))
        assertFalse(r.getBoolean("success")); assertEquals("SOURCES_UNAVAILABLE", r.getString("error_code"))
        assertTrue(JSONObject(views.result(request(step("translate text")),
            ToolScout.Result(listOf(emptyList()), fine))).getBoolean("success"))
    }

    @Test fun theLargestAnswerStaysWholeInsideTheModelsLimit() {
        val rows = Array(ToolRequest.MAX_STEPS) { step("n".repeat(ToolRequest.MAX_NEED)) }
        val long = "\"é".repeat(400)
        val picks = List(ToolRequest.MAX_STEPS) { i -> List(ToolPicker.SHOWN) { j ->
            pick(withSchema(option("composio:K$i$j", "T".repeat(200), long), 900)) } }
        val text = views.result(request(*rows), ToolScout.Result(picks, fine))
        assertTrue("${text.length}", text.length <= 8_000)
        assertEquals(ToolRequest.MAX_STEPS, JSONObject(text).getJSONArray("steps").length())
    }

    @Test fun detailsGiveTheExactSchemaOrSayItDoesNotFit() {
        assertEquals("object", JSONObject(views.details("1.1", option("mcp:a", "a")))
            .getJSONObject("input_schema").getString("type"))
        assertEquals("SCHEMA_TOO_LARGE", JSONObject(views.details("1.1",
            withSchema(option("mcp:a", "a"), 7_001))).getString("error_code"))
    }
}
