package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class McpViewsTest {
    private val store = McpStore(File(File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }, "s.json"))
    private val hub = McpHub(store, { McpClient(it.id, it.url, McpTransport(FakeMcpServer().client())) })
    private val views = McpViews(hub)

    private fun server(tools: List<ToolRecord>) = McpServer("s", "Docs", "https://a.example.com/m", McpSource.OWNER,
        McpCost.FREE, false, emptyList(), tools, 1L, null)

    private fun tool(n: Int) =
        ToolRecord("tool_$n", "d".repeat(50), "h$n", "d", null, null, FixtureResult.NONE, 0, null)

    @Test fun aLongListIsPagedAndEveryPageFitsTheLimit() {
        val s = server((1..200).map { tool(it) }); var offset = 0; var seen = 0
        while (true) {
            val j = JSONObject(views.listPage(s, offset))
            assertTrue(j.toString().length < McpViews.PAGE_CHARS + 400); seen += j.getInt("returned")
            if (j.getBoolean("complete")) break
            offset = j.getInt("next_offset")
        }
        assertEquals(200, seen)
    }

    @Test fun anUnknownToolIsRefusedAndAnEmptyServerIsComplete() {
        assertTrue(views.inspect(server(emptyList()), "nope").contains("UNKNOWN_TOOL"))
        assertTrue(JSONObject(views.listPage(server(emptyList()), 0)).getBoolean("complete"))
    }

    @Test fun theSummaryCountsColoursAndNothingQualifiesWhenThereAreNoTools() {
        val sum = views.summary(server(listOf(tool(1))))
        assertEquals(1, sum.getInt("tools")); assertEquals(1, sum.getInt("yellow"))
        assertEquals(0, sum.getInt("green"))
        assertTrue(views.best(listOf(server(emptyList()))).isNull("winner"))
    }
}
