package org.ecangi.agent.web

import org.junit.Assert.*
import org.junit.Test

class SearxngBuiltInFallbackTest {
    @Test fun builtInDefaultsAreRealHostCandidatesNotExampleDomains() {
        val hosts = SearxngConfiguration.DEFAULT_HOSTS
        assertTrue(hosts.size >= 2)
        assertTrue(hosts.distinct().size == hosts.size)
        assertTrue(hosts.all(SearxngConfiguration::isSafeEndpoint))
        assertTrue(hosts.none { it.contains("example.org") })
    }
}
