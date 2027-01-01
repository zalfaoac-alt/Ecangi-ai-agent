package org.ecangi.agent.iaaa.mcp

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** X-01, MCP-09: one authority gates every MCP request, whoever asks (the model's tools or the owner's screen). */
class McpAuthorityTest {
    private val url = "https://tools.example.com/mcp"
    private val dir = File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }

    @After fun reset() { McpAuthority.current = { 0L } }

    private fun client(fake: FakeMcpServer) = McpClient("s1", url, McpTransport(fake.client()), { null })
    private fun code(block: () -> Unit): String = try { block(); "no failure" } catch (e: McpFailure) { e.code }

    @Test fun nothingIsSentWhileStoppedOrDisabled() {
        McpAuthority.current = { null }
        val fake = FakeMcpServer()
        assertEquals("STOPPED", code { client(fake).initialize() })
        assertTrue("zero wire calls while stopped", fake.methods.isEmpty())
    }

    @Test fun aStopBetweenTwoStepsEndsTheOperationBeforeTheNextSend() {
        var generation: Long? = 7L
        McpAuthority.current = { generation }
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)))
        val c = client(fake)
        c.initialize()
        generation = null
        assertEquals("STOPPED", code { c.listTools() })
        assertEquals(listOf("initialize", "notifications/initialized"), fake.methods)
    }

    @Test fun aQuickDisableAndEnableDoesNotLetOldWorkContinue() {
        var generation: Long? = 1L
        McpAuthority.current = { generation }
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)))
        val c = client(fake)
        c.initialize()
        generation = 2L   // stopped and re-enabled: a new generation
        assertEquals("STOPPED", code { c.listTools() })
        assertFalse(fake.methods.contains("tools/list"))
    }

    @Test fun theOwnersScreenPathIsRefusedToo() {
        McpAuthority.current = { null }
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)))
        val store = McpStore(File(dir, "a.json"))
        val hub = McpHub(store, { McpClient(it.id, it.url, McpTransport(fake.client())) })
        val id = hub.add("Docs", url, McpSource.OWNER, McpCost.FREE).text
        val refreshed = hub.refresh(id)
        assertFalse(refreshed.ok); assertEquals("STOPPED", refreshed.code)
        assertTrue("zero requests reached the wire", fake.methods.isEmpty())
        McpAuthority.current = { 1L }
        assertTrue("the same screen action works again after resuming", hub.refresh(id).ok)
        assertTrue(fake.methods.contains("tools/list"))
    }

    @Test fun resumingAllowsTheSameOperationAgain() {
        McpAuthority.current = { null }
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("lookup", true)))
        assertEquals("STOPPED", code { client(fake).initialize() })
        McpAuthority.current = { 3L }
        assertEquals("2025-11-25", client(fake).initialize())
    }
}
