package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class McpClientTest {
    private val url = "https://tools.example.com/mcp"
    private fun client(fake: FakeMcpServer, token: String? = null) =
        McpClient("s1", url, McpTransport(fake.client()), { token })
    private fun code(block: () -> Unit): String = try { block(); "no failure" } catch (e: McpFailure) { e.code }

    @Test fun theRevisionIsNegotiatedAndTheInitializedNoticeIsSent() {
        val fake = FakeMcpServer(); assertEquals("2025-11-25", client(fake).initialize())
        assertEquals(listOf("initialize", "notifications/initialized"), fake.methods)
        assertEquals("2025-11-25", fake.protocolHeaders.last())
    }

    @Test fun olderKnownRevisionsAreAccepted() {
        assertEquals("2025-03-26", client(FakeMcpServer(version = "2025-03-26")).initialize())
    }

    @Test fun anUnknownRevisionIsRefusedNotGuessed() {
        assertEquals("UNSUPPORTED_VERSION", code { client(FakeMcpServer(version = "2099-01-01")).initialize() })
    }

    @Test fun aServerWithoutToolsIsRefused() {
        assertEquals("NO_TOOLS", code { client(FakeMcpServer().apply { withTools = false }).initialize() })
    }

    @Test fun allPagesAreCollected() {
        val fake = FakeMcpServer(tools = (1..5).map { FakeMcpServer.tool("t$it") }, pageSize = 2)
        val c = client(fake); c.initialize()
        assertEquals((1..5).map { "t$it" }, c.listTools().map { it.name })
        assertEquals(3, fake.methods.count { it == "tools/list" })
    }

    @Test fun aDuplicateToolNameIsRefused() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"), FakeMcpServer.tool("a")))
        val c = client(fake); c.initialize()
        assertEquals("DUPLICATE_TOOL", code { c.listTools() })
    }

    @Test fun anEventStreamAnswerWorks() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { sse = true }
        val c = client(fake); c.initialize(); assertEquals(1, c.listTools().size)
    }

    @Test fun aCallReturnsTextAndTheErrorFlag() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a")),
            onCall = { name, args -> (name == "bad") to "got ${args.optString("q")}" })
        val c = client(fake); c.initialize()
        assertEquals(McpClient.CallResult(false, "got hi"), c.callTool("a", JSONObject().put("q", "hi")))
        assertTrue(c.callTool("bad", JSONObject()).isError)
    }

    @Test fun nothingWorksBeforeInitialize() {
        try { client(FakeMcpServer()).listTools(); fail("must refuse") } catch (_: IllegalStateException) { }
    }

    @Test fun theTokenGoesOnlyToTheConfiguredServer() {
        val fake = FakeMcpServer(); client(fake, "secret").initialize()
        assertTrue(fake.authHeaders.all { it == "Bearer secret" })
    }

    @Test fun aSessionTheServerEndedIsOpenedAgainOnceToReadTheList() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { forgetBefore = "tools/list" }
        val c = client(fake); c.initialize()
        assertEquals(1, c.listTools().size)
        assertEquals(2, fake.methods.count { it == "initialize" })
        assertEquals("the ended number is not sent again", null,
            fake.sessionHeaders[fake.methods.lastIndexOf("initialize")])
    }

    @Test fun aServerThatKeepsEndingTheSessionIsAskedOnlyTwice() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a")))
        val c = client(fake); c.initialize()
        fake.status = 404
        assertEquals("HTTP_404", code { c.listTools() })
        assertEquals(1, fake.methods.count { it == "tools/list" })
        assertEquals(2, fake.methods.count { it == "initialize" })
    }

    @Test fun aCallWhoseSessionEndedIsNamedAndNeverRepeated() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { forgetBefore = "tools/call" }
        val c = client(fake); c.initialize()
        assertEquals("SESSION_ENDED", code { c.callTool("a", JSONObject()) })
        assertEquals(1, fake.methods.count { it == "tools/call" })
    }

    @Test fun aResultWithoutContentIsAnUnknownOutcomeNeverASuccess() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { emptyCallResult = true }
        val c = client(fake); c.initialize()
        assertEquals("OUTCOME_UNKNOWN", code { c.callTool("a", JSONObject()) })
    }

    @Test fun aBrokenConnectionAfterTheSendIsUnknownNotAFailureToRetry() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { callStatus = 503 }
        val c = client(fake); c.initialize()
        assertEquals("OUTCOME_UNKNOWN", code { c.callTool("a", JSONObject()) })
        assertEquals(1, fake.methods.count { it == "tools/call" })
    }

    @Test fun aRefusalThatProvesNothingRanIsReportedAsItIs() {
        val fake = FakeMcpServer(tools = listOf(FakeMcpServer.tool("a"))).apply { callStatus = 429 }
        val c = client(fake); c.initialize()
        assertEquals("RATE_LIMITED", code { c.callTool("a", JSONObject()) })
    }
}
