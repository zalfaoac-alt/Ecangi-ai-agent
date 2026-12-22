package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarSourcesTest {
    @Test fun knownPublisherIsNotAuthorizationForScraping() {
        val policies = RadarSources.policies(false)
        val registry = OpportunitySourceRegistry(policies)
        assertTrue(policies.size >= 9)
        assertTrue(policies.none { registry.canAcquire(it.id) })
        val authorized = RadarSources.policies(true)
        val allowed = OpportunitySourceRegistry(authorized)
        assertEquals(listOf(ReliefWebAdapter.ID), authorized.map { it.id }.filter(allowed::canAcquire))
    }
}
