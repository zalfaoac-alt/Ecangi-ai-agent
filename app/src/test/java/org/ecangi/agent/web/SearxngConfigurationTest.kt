package org.ecangi.agent.web

import org.junit.Assert.*
import org.junit.Test

class SearxngConfigurationTest {
    @Test fun acceptsPublicHttpsInstanceOnly() {
        assertTrue(SearxngConfiguration.isSafeEndpoint("https://search.example.org"))
        assertFalse(SearxngConfiguration.isSafeEndpoint("http://search.example.org"))
        assertFalse(SearxngConfiguration.isSafeEndpoint("https://127.0.0.1"))
        assertFalse(SearxngConfiguration.isSafeEndpoint("https://user:password@search.example.org"))
        assertFalse(SearxngConfiguration.isSafeEndpoint("https://search.example.org/admin"))
        assertFalse(SearxngConfiguration.isSafeEndpoint("https://myserver.local"))
    }
}
