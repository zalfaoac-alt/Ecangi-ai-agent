package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.mcp.FixtureResult
import org.ecangi.agent.iaaa.mcp.McpCost
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.app
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.hit
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.record
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.server
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSourcesTest {
    private fun bound(module: String, name: String) = ModuleRegistry.BoundTool(module, object : NativeTool {
        override val definition = ToolDefinition(name, "about $name", JSONObject())
        override suspend fun execute(arguments: JSONObject) = "{}"
    }, ToolPermission.READ_ONLY)

    @Test fun phoneToolsAreOfferedWithoutTheConnectorsThemselves() {
        val found = ToolSources.phone(listOf(bound("personal", "read_calendar"), bound("composio", "composio_execute"),
            bound("mcp", "mcp_read"), bound("council", "council_ask"), bound("orchestra", "tool_find"),
            bound("photos", "photos_describe"), bound("overnight", "overnight_add")))
        assertEquals(listOf("read_calendar", "photos_describe", "overnight_add"), found.map { it.title })
        assertEquals("work that calls an outside model is not called free",
            listOf(ToolCost.FREE, ToolCost.UNKNOWN, ToolCost.UNKNOWN), found.map { it.cost })
        assertTrue(found.all { it.readiness == Readiness.READY })
    }

    @Test fun appToolsSayWhetherTheyAreConnectedAndHowToCallThem() {
        val found = ToolSources.composio(listOf(hit("SHEETS_READ", "SHEETS", "Read"),
            hit("NOTION_ADD", "notion", "Add"), hit("OFF_TOOL", "off", "x"), hit("GONE_TOOL", "gone", "x"),
            hit("COMPOSIO_REMOTE_BASH", "sheets", "x"), hit("FREE_TOOL", "open", "x")),
            listOf(app("sheets", connected = true), app("notion"), app("off", enabled = false),
                app("open", noAuth = true)))
        assertEquals(listOf("SHEETS_READ", "NOTION_ADD", "FREE_TOOL"), found.map { it.title })
        assertEquals(listOf(Readiness.CONNECTED, Readiness.NEEDS_CONNECTION, Readiness.CONNECTED),
            found.map { it.readiness })
        assertEquals("composio_execute", found[0].call.getString("tool"))
        assertEquals("composio_connect", found[1].call.getString("tool"))
        val then = found[1].call.getJSONObject("then")
        assertEquals("NOTION_ADD", then.getJSONObject("arguments").getString("tool_slug"))
        assertTrue("a price that is not known is not free", found.all { it.cost == ToolCost.UNKNOWN })
    }

    @Test fun withoutTheAppListNothingIsCalledConnectedOnTheSearchsWord() {
        val found = ToolSources.composio(listOf(hit("A_B", "a", "x", connected = true), hit("C_D", "c", "x"),
            hit("bad slug!", "a", "x", connected = true)), null)
        assertEquals(listOf(Readiness.UNVERIFIED, Readiness.UNVERIFIED), found.map { it.readiness })
        assertTrue(found.all { it.call.getString("tool") == "composio_connect" })
        val off = ToolSources.composio(listOf(hit("A_B", "a", "x", connected = true)),
            listOf(app("a", enabled = false)))
        assertTrue("an app the list shows as off is not offered, whatever the search says", off.isEmpty())
    }

    @Test fun serverToolsFollowTheirColourAndRedOnesNeverAppear() {
        val s = server("s1", record("proven", "x", proven = true), record("unproven", "x"),
            record("wipe", "x").copy(destructiveHint = true), record("no_schema", "x").copy(schema = null),
            record("broken", "x").copy(fixture = FixtureResult.FAIL))
        val found = ToolSources.mcp(listOf(s), OrchestraFixtures.NOW)
        assertEquals(listOf("proven", "unproven"), found.map { it.title })
        assertEquals(listOf("mcp_read", "mcp_act"), found.map { it.call.getString("tool") })
        assertEquals(listOf(Readiness.READY, Readiness.OWNER_APPROVES_CALL), found.map { it.readiness })
        assertEquals("c-proven", found[0].call.getJSONObject("arguments").getString("contract"))
        assertEquals(ToolCost.PAID, ToolSources.mcp(listOf(server("s2", record("p", "x"), cost = McpCost.PAID)),
            OrchestraFixtures.NOW).single().cost)
    }

    @Test fun unknownServersAreLeadsAndKnownOnesAreNotRepeated() {
        val found = ToolSources.leads(listOf(OrchestraFixtures.lead("new", "https://new.example.com/mcp"),
            OrchestraFixtures.lead("old", "https://old.example.com/mcp")), setOf("https://old.example.com/mcp"))
        assertEquals("new", found.single().title)
        assertEquals(Readiness.LEAD_ONLY, found.single().readiness)
        assertEquals("mcp_add_server", found.single().call.getString("tool"))
    }
}
