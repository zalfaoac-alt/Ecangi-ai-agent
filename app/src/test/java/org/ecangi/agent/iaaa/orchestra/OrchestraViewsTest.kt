package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.covered
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.pick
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
    private val fine = covered(ToolRequest.MAX_STEPS)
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
        val r = request(step("read a sheet"), step("translate text", after = listOf(1)))
        val open = listOf(pick(option("mcp:s/t", "t")))
        fun first(serves: Boolean) = JSONObject(views.result(r, ToolScout.Result(
            listOf(listOf(pick(option("composio:A", "A"), serves = serves)), open), fine)))
            .getJSONArray("steps").getJSONObject(0)
        assertTrue(first(false).has("chain_warning"))
        assertTrue(first(false).getJSONArray("options").getJSONObject(0).getBoolean("breaks_chain"))
        assertFalse(first(true).has("chain_warning"))
    }

    @Test fun aStepThatWasNotFullySearchedIsNeverCalledWithoutMatch() {
        val r = request(step("translate text"), step("schedule a truck"))
        fun of(picks: List<List<ToolPicker.Pick>>, c: Coverage) =
            JSONObject(views.result(r, ToolScout.Result(picks, c)))
        fun status(o: JSONObject, i: Int) = o.getJSONArray("steps").getJSONObject(i).getString("status")
        val hit = listOf(pick(option("mcp:s/t", "t")))
        val partial = of(listOf(hit, emptyList()), covered(2, 1 to "NETWORK"))
        assertTrue(partial.getBoolean("success")); assertEquals("FOUND", status(partial, 0))
        assertEquals("SEARCH_INCOMPLETE", status(partial, 1))
        assertEquals("NETWORK", partial.getJSONArray("steps").getJSONObject(1).getJSONObject("not_fully_searched")
            .getString("composio"))
        val broken = of(listOf(emptyList(), emptyList()), covered(2, 0 to "NETWORK", 1 to "NETWORK"))
        assertFalse(broken.getBoolean("success")); assertEquals("SOURCES_UNAVAILABLE", broken.getString("error_code"))
        assertEquals("SEARCH_INCOMPLETE", status(broken, 0))
        assertEquals("NO_MATCH_IN_SEARCHED_SOURCES", status(of(listOf(emptyList(), emptyList()), covered(2)), 0))
        listOf(Coverage.NO_CATALOG, Coverage.MORE, Coverage.NO_TOPIC, Coverage.OFF).forEach {
            assertEquals(it, "SEARCH_INCOMPLETE", status(of(listOf(emptyList(), hit), covered(2, 0 to it)), 0))
        }
    }

    @Test fun aPossibleToolIsNotPresentedAsFound() {
        val row = JSONObject(views.result(request(step("translate text")), ToolScout.Result(
            listOf(listOf(pick(option("composio:R", "RADAR"), confirmed = false))), fine))).getJSONArray("steps")
            .getJSONObject(0)
        assertEquals("UNCONFIRMED_MATCHES_ONLY", row.getString("status"))
        assertEquals("UNCONFIRMED", row.getJSONArray("options").getJSONObject(0).getString("match"))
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
