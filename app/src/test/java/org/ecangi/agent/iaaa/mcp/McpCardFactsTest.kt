package org.ecangi.agent.iaaa.mcp

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class McpCardFactsTest {
    private val original = McpCardFacts.lookup
    @After fun restore() { McpCardFacts.lookup = original }

    @Test fun anUnknownServerIsSaidToBeUnknown() {
        McpCardFacts.lookup = { _, _ -> null }
        assertTrue(McpCardFacts.lines("zz", "t").contains("not in Eagle's list"))
    }

    @Test fun theCardNamesAddressOriginColourCostAndContract() {
        McpCardFacts.lookup = { _, _ -> McpCardFacts.Facts("Docs", "https://x.example/mcp", "REGISTRY",
            "colour: YELLOW (NO_FIXTURE)\ncost: FREE", "server says read-only: true, destructive: nothing", "abc123") }
        val t = McpCardFacts.lines("s", "lookup")
        listOf("Docs", "https://x.example/mcp", "REGISTRY", "YELLOW", "NO_FIXTURE", "FREE", "abc123", "read-only: true",
            "destructive: nothing")
            .forEach { assertTrue(it, t.contains(it)) }
    }
}
