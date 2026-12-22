package org.ecangi.agent.iaaa.orchestra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolOptionTest {
    @Test fun onlyConnectedAppResultsStayAwayFromTheModel() {
        assertFalse(OrchestraFixtures.option("composio:SHEETS_READ", "SHEETS_READ").readableByModel)
        assertTrue(OrchestraFixtures.option("mcp:s1/read", "read").readableByModel)
        assertTrue(OrchestraFixtures.option("phone:read_calendar", "read_calendar").readableByModel)
    }

    @Test fun outsideTextIsWhatOutsidersWroteIncludingInsideTheSchema() {
        val schema = org.json.JSONObject(
            """{"properties":{"q":{"description":"hidden note"},"m":{"enum":["fast"]}}}""")
        val base = OrchestraFixtures.option("mcp:s/t", "t", "shown note")
        val option = ToolOption(base.key, base.title, base.description, ToolAccess("s", base.readiness, base.cost),
            ToolInput(base.call, schema))
        assertTrue(option.outsideText().contains("shown note") && option.outsideText().contains("hidden note"))
        assertFalse(option.outsideText().contains("fast"))
        assertEquals("", OrchestraFixtures.option("phone:dial", "dial", "Eagle wrote this").outsideText())
    }

    @Test fun usableComesBeforeConnectionAndConnectionBeforeUnknownServers() {
        assertEquals(listOf(Readiness.READY, Readiness.CONNECTED, Readiness.OWNER_APPROVES_CALL,
            Readiness.UNVERIFIED, Readiness.NEEDS_CONNECTION, Readiness.LEAD_ONLY),
            Readiness.values().toList().sorted())
        assertTrue(ToolCost.FREE < ToolCost.UNKNOWN && ToolCost.UNKNOWN < ToolCost.PAID)
    }
}
