package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRegistrySourceTest {
    private fun row(name: String, type: String = "streamable-http", url: String = "https://$name.example.com/mcp",
        status: String = "active",
                    latest: Boolean = true) = """{"server":{"name":"$name","description":"d $name","version":"1.0","remotes":[{"type":"$type","url":"$url"}]},
        "_meta":{"io.modelcontextprotocol.registry/official":{"status":"$status","isLatest":$latest}}}"""
    private fun page(vararg rows: String) = """{"servers":[${rows.joinToString(",")}],"metadata":{"count":${rows.size}}}"""

    @Test fun activeLatestRemoteServersAreCandidates() {
        val found = McpRegistrySource.parse(page(row("a"), row("b")))
        assertEquals(listOf("a", "b"), found.map { it.name });
            assertEquals("https://a.example.com/mcp", found.first().url)
    }

    @Test fun inactiveOldOrNonRemoteEntriesAreSkipped() {
        val found = McpRegistrySource.parse(page(row("old", latest = false), row("dead", status = "deprecated"),
            row("sse", type = "sse"), row("plain", url = "http://plain.example.com/mcp"), row("ok")))
        assertEquals(listOf("ok"), found.map { it.name })
    }

    @Test fun theSameEndpointIsListedOnce() {
        assertEquals(1, McpRegistrySource.parse(page(row("a"), row("a"))).size)
    }

    @Test fun garbageGivesNothing() {
        assertTrue(McpRegistrySource.parse("<html>").isEmpty()); assertTrue(McpRegistrySource.parse("{}").isEmpty())
    }

    @Test fun theQueryIsEncodedAndShortOnesAreIgnored() {
        var asked = ""
        val source = McpRegistrySource({ asked = it; page(row("a")) })
        assertTrue(source.search("a").candidates.isEmpty()); assertEquals("", asked)
        assertEquals(1, source.search("docs & more").candidates.size)
        assertTrue(asked, asked.startsWith(McpRegistrySource.BASE) && asked.contains("search=docs+%26+more"))
    }

    @Test fun aMalformedAnswerIsAFailureNotAnEmptyResult() {
        val source = McpRegistrySource({ "<html>" })
        try { source.search("docs"); org.junit.Assert.fail("expected MALFORMED") }
        catch (e: McpFailure) { assertEquals("MALFORMED", e.code) }
        assertTrue(McpRegistrySource.page("{\"servers\":[]}")!!.candidates.isEmpty())
    }

    @Test fun furtherPagesAreReportedNotSilentlyDropped() {
        val more = McpRegistrySource.page("{\"servers\":[],\"metadata\":{\"nextCursor\":\"abc\"}}")!!
        assertTrue(more.more); assertFalse(McpRegistrySource.page("{\"servers\":[]}")!!.more)
    }

    @Test fun aSearchFromAnEarlierGenerationSendsNothingAlsoWhenStoppedAtTheLastMoment() {
        val before = McpAuthority.current
        try {
            var generation = 1L
            McpAuthority.current = { generation }
            fun code(source: McpRegistrySource) = runCatching { source.search("docs") }.exceptionOrNull()
                .let { (it as McpFailure).code }
            var opened = 0
            assertEquals("STOPPED", code(McpRegistrySource.scoped(0L) { opened++ })); assertEquals(0, opened)
            assertEquals("STOPPED", code(McpRegistrySource.scoped(null) { opened++ })); assertEquals(0, opened)
            // The stop falls between registering the request and sending it.
            assertEquals("STOPPED", code(McpRegistrySource.scoped(1L) { opened++; generation = 2 }))
            assertEquals(1, opened)
        } finally { McpAuthority.current = before }
    }
}
