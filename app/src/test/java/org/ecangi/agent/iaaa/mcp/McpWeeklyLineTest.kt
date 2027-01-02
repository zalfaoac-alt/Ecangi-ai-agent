package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class McpWeeklyLineTest {
    private val hub = McpHub(McpStore(File.createTempFile("mcp", ".json")), { error("no network in this test") })

    @Test fun aNeverCheckedServerSaysSo() {
        val line = McpWeeklyLine.lines(listOf(McpServer("s", "Docs", "https://a.example.com/m", McpSource.OWNER,
            McpCost.UNKNOWN)), hub).single()
        assertTrue(line, line.contains("never checked") && line.contains("cost unknown") &&
            line.contains("green 0, yellow 0, red 0"))
    }

    @Test fun aHealthyCheckedServerKeepsItsGreenTool() {
        val s = McpServer("s", "Docs", "https://a.example.com/m", McpSource.OWNER, McpCost.FREE, true, emptyList(),
            listOf(ToolRecord("a", "d", "h", "d", true, null, FixtureResult.PASS, System.currentTimeMillis(), "h")),
            System.currentTimeMillis(), null)
        val line = McpWeeklyLine.lines(listOf(s), hub).single()
        assertTrue(line, line.contains("green 1") && line.contains("reachable at last check"))
    }

    @Test fun measuredFactsAppearAndNothingElse() {
        val s = McpServer("s", "Docs", "https://a.example.com/m", McpSource.OWNER, McpCost.FREE, true, emptyList(),
            listOf(ToolRecord("a", "d", "h", "d", true, null, FixtureResult.PASS, System.currentTimeMillis(), "h"),
            ToolRecord("b", "d", "h", "d", null, null, FixtureResult.FAIL, 1)),
            1_700_000_000_000L, "NETWORK")
        val line = McpWeeklyLine.lines(listOf(s), hub).single()
        // the last check failed, so a tool that would be green is only yellow: a failed health check is not "qualified"
        assertTrue(line, line.contains("green 0, yellow 1") && line.contains("red 1") &&
            line.contains("tests passed 1, failed 1") &&
            line.contains("last check failed: NETWORK") && line.contains(Regex("(AM|PM)")))
        assertFalse(line.contains("https://"))
    }
}
