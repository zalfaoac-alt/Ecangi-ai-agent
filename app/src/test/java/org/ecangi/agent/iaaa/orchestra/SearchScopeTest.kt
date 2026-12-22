package org.ecangi.agent.iaaa.orchestra

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScopeTest {
    private var apps = true
    private var servers = true
    private val scope = SearchScope({ apps }, { servers })
    private fun call() = OkHttpClient().newCall(Request.Builder().url("https://example.com/").build())

    @Test fun runningOutOfTimeEndsAHalfWithoutCallingItRevoked() {
        val open = call(); scope.opened(open)
        scope.cancelServers()
        assertTrue(open.isCanceled()); assertFalse(scope.serversLive()); assertFalse(scope.serversRevoked())
        val late = call(); scope.opened(late)
        assertTrue("a request opened afterwards is cancelled too", late.isCanceled())
        assertTrue(scope.composioLive())
        scope.composio.cancel(); assertFalse(scope.composioLive()); assertFalse(scope.composioRevoked())
    }

    @Test fun takingAModuleAwayRevokesOnlyItsHalf() {
        apps = false; assertTrue(scope.composioRevoked()); assertTrue(scope.serversLive())
        servers = false; assertTrue(scope.serversRevoked())
    }
}
