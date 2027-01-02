package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpModelTest {
    @Test fun aNewServerIsNeverAllowedToReadOnItsOwn() {
        val s = McpServer("s", "n", "https://a.example.com/m", McpSource.REGISTRY, McpCost.UNKNOWN)
        assertFalse(s.ownerAutoRead); assertTrue(s.tools.isEmpty()); assertTrue(s.fixtures.isEmpty());
            assertNull(s.lastError)
    }

    @Test fun aNewToolHasNoTestResult() {
        val t = ToolRecord("a", "d", "h", "dh", null, null)
        assertEquals(FixtureResult.NONE, t.fixture); assertNull(t.verifiedHash); assertEquals(0, t.fixtureAt)
    }
}
