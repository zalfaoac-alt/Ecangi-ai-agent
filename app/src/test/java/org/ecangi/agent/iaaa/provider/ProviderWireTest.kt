package org.ecangi.agent.iaaa.provider

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ProviderWireTest {
    @Test fun everyRequestAsksAgainAndARefusedOneNeverLeaves() {
        assertNull("no detour outside a test", ProviderWire.detour)
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setBody("ok")) }
            var allowed = true
            var asked = 0
            val client = ProviderWire.client { asked++; if (!allowed) throw IOException("withdrawn") }
            fun send() = client.newCall(Request.Builder().url(server.url("/v1")).build()).execute()
                .use { it.body?.string() }
            assertEquals("ok", send())
            allowed = false
            assertTrue(runCatching { send() }.exceptionOrNull() is IOException)
            assertEquals(2, asked)
            assertEquals("the second one did not reach the service", 1, server.requestCount)
        }
    }
}
