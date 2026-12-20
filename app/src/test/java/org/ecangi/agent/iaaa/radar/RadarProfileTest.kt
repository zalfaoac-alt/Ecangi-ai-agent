package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RadarProfileTest {
    @Test fun onlyConfirmedNonConflictingNonSensitiveProfileFactsAndRevisions() {
        val fact = FactStore.Fact("confirmed", "Owner fact", FactStore.Kind.PROFILE, 1, 2)
        val facts = listOf(fact, fact.copy(id = "private", sensitive = true),
            fact.copy(id = "conflict"), fact.copy(id = "inferred", status = FactStore.Status.PROVISIONAL),
            fact.copy(id = "trashed", trashed = true), fact.copy(id = "other", kind = FactStore.Kind.FACT))
        val result = RadarProfile.project(facts, setOf("conflict"))
        assertEquals(listOf("confirmed"), result.facts.map { it.id })
        assertEquals(result, RadarProfile.project(facts.reversed(), setOf("conflict")))
        assertNotEquals(result.revision, RadarProfile.project(listOf(fact.copy(text = "Correction")),
            emptySet()).revision)
    }
}
