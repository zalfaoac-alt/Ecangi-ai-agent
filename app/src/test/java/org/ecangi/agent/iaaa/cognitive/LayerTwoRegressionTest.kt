package org.ecangi.agent.iaaa.cognitive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerTwoRegressionTest {
    @Test fun relevantRecordsAreNotLimitedToEightFourOrSix() {
        val direct = (1..10).map { PersonalGraph.Record("Sami note $it [about: Sami; Group$it]", "note") }
        val indirect = (1..10).flatMap { group ->
            (1..5).map { PersonalGraph.Record("Group$group detail $it", "note") }
        }
        val linked = PersonalGraph.connect(listOf("Sami"), direct + indirect)
        assertEquals(10, linked.direct.getValue("Sami").size)
        assertEquals(10, linked.linked.size)
        assertEquals(5, linked.linked.first { it.name == "Group10" }.records.size)
    }

    @Test fun modelReceivesProvenanceAndCanQualifyUncertainAliases() {
        val record = PersonalGraph.Record("Samy leads the pilot", "note")
        val envelope = JSONObject(PersonalGraph.json(PersonalGraph.connect(listOf("Samy"), listOf(record))))
        val row = envelope.getJSONObject("about").getJSONArray("Samy").getJSONObject(0)
        assertEquals("note", row.getString("source"))
        assertTrue(row.has("date"))
        assertTrue(row.has("status"))
        assertTrue(envelope.getString("note").contains("inference"))
    }

    @Test fun appliesCharacterBudgetAndResumesWithoutRecordCountCaps() {
        val rows = (1..16).map {
            PersonalGraph.Record("Sami #" + it + " " + "x".repeat(120), "owner",
                it.toLong(), "confirmed", "record:$it", true)
        } + PersonalGraph.Record("Sami uncertain newer item", "model", 200, "provisional", "inference")
        val graph = PersonalGraph.connect(listOf("Sami"), rows)
        val found = mutableListOf<String>()
        var offset = 0
        do {
            val raw = PersonalGraph.json(graph, budget = 1000, offset = offset)
            assertTrue(raw.length <= 1000)
            val data = JSONObject(raw)
            val records = data.getJSONObject("about").getJSONArray("Sami")
            for (i in 0 until records.length()) found += records.getJSONObject(i).getString("ref")
            val next = data.optInt("next_offset", -1)
            if (next >= 0) assertTrue(next > offset)
            assertEquals(next >= 0, data.getBoolean("more"))
            offset = next
        } while (offset >= 0)
        assertEquals((16 downTo 1).map { "record:$it" } + "inference", found)
    }

    @Test fun anUntaggedArabicAndLatinVariantCanBothBeSearchedWithoutAssertingIdentity() {
        val result = PersonalGraph.connect(listOf("سامي", "Samy"), listOf(
            PersonalGraph.Record("سامي يدير المشروع", "note"),
            PersonalGraph.Record("Samy wrote the timeline", "fact")))
        val data = JSONObject(PersonalGraph.json(result))
        assertEquals(1, data.getJSONObject("about").getJSONArray("سامي").length())
        assertEquals(1, data.getJSONObject("about").getJSONArray("Samy").length())
        assertTrue(data.getString("note").contains("unconfirmed association as an inference"))
    }
}
