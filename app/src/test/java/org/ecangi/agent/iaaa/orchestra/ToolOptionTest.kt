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

    @Test fun usableComesBeforeConnectionAndConnectionBeforeUnknownServers() {
        assertEquals(listOf(Readiness.READY, Readiness.OWNER_APPROVES_CALL, Readiness.NEEDS_CONNECTION,
            Readiness.LEAD_ONLY), Readiness.values().toList().sorted())
        assertTrue(ToolCost.FREE < ToolCost.UNKNOWN && ToolCost.UNKNOWN < ToolCost.PAID)
    }
}
