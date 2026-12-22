package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.mcp.McpHub
import org.ecangi.agent.iaaa.mcp.McpModule
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LivePortsTest {
    private val dir = Files.createTempDirectory("live-ports").toFile()
    private val registry = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
    private val store = McpStore(File(dir, "mcp_servers.json"))
    private val ports = LivePorts({ null }, store, registry)

    @Test fun serverToolsAreProposedOnlyWhileTheirModuleIsOn() {
        store.put(OrchestraFixtures.server("s1", OrchestraFixtures.record("read_docs", "Read docs")))
        registry.register(McpModule(McpHub(store, { error("no call here") }), store))
        assertFalse(ports.begin().serversLive())
        assertTrue(registry.setEnabled(McpModule.ID, true, confirmed = true))
        val scope = ports.begin()
        assertTrue(scope.serversLive()); assertEquals("mcp:s1/read_docs", ports.knownMcp().single().key)
        registry.setEnabled(McpModule.ID, false); registry.setEnabled(McpModule.ID, true, confirmed = true)
        assertFalse("a quick off and on ends the old search", scope.serversLive())
        assertTrue(ports.begin().serversLive())
        assertEquals(setOf("https://s1.example.com/mcp"), ports.knownUrls())
        assertTrue("connectors are not phone tools", ports.phone().isEmpty())
    }

    @Test fun withoutAKeyConnectedAppsAreOff() {
        val scope = ports.begin()
        assertFalse(scope.composioLive())
        assertTrue(ports.composioSearch(scope, "translate text").isEmpty() && ports.composioCatalog(scope).isEmpty())
    }

    @Test fun theWholeSearchWorksOverTheRealPorts() {
        registry.register(OrchestraModule(ports, OrchestraFixtures.experience()))
        assertTrue(registry.setEnabled(OrchestraModule.ID, true))
        val find = registry.enabledTools().single { it.tool.definition.name == OrchestraModule.FIND }.tool
        val owner = org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("translate this")
        val out = JSONObject(kotlinx.coroutines.runBlocking(owner) {
            find.execute(OrchestraFixtures.steps("translate text"))
        })
        assertEquals("SWITCHED_OFF", out.getJSONObject("sources").getString("composio"))
        assertEquals("SEARCH_INCOMPLETE", out.getJSONArray("steps").getJSONObject(0).getString("status"))
        registry.setEnabled(OrchestraModule.ID, false)
    }
}
