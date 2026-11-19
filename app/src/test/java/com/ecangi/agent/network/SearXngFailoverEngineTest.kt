package com.ecangi.agent.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearXngFailoverEngineTest {
    @Test fun knownInstanceOrderAndRotation() {
        val engine = SearXngFailoverEngine()
        assertEquals("https://search.sapti.me", engine.getActiveSearxngUrl())
        assertEquals("https://searx.be", engine.rotateInstance())
        assertEquals("https://paulgo.io", engine.rotateInstance())
        assertEquals(5, SearXngFailoverEngine.DEFAULT_STRONG_SEARXNG_INSTANCES.size)
    }

    @Test fun customHostComesFirstButExamplePlaceholderDoesNot() {
        assertEquals("https://owner.example.com",
            SearXngFailoverEngine(userConfiguredSearxngUrl = "https://owner.example.com/")
                .getActiveSearxngUrl())
        assertEquals("https://search.sapti.me",
            SearXngFailoverEngine(userConfiguredSearxngUrl = "https://search.example.org")
                .getActiveSearxngUrl())
    }

    @Test fun invalidOrEmptyInputsDoNotMakeNetworkRequests() = runBlocking {
        val engine = SearXngFailoverEngine()
        val blank = engine.search("   ")
        assertFalse(blank.success)
        assertEquals("empty_query", blank.failureReason)
        val invalid = engine.fetchRawPage("content://local-document")
        assertFalse(invalid.success)
        assertEquals("invalid_url_scheme", invalid.failureReason)
    }
}
