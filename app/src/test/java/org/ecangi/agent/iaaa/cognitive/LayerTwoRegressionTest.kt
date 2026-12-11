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
}
