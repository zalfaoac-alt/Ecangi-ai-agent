package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContextCompositionTest {
    private val marker = "fixture approved orchard budget"
    private val fact = FactStore.Fact("fixture", marker, FactStore.Kind.FACT, 1, 1,
        source = "owner", status = FactStore.Status.CONFIRMED)

    @Test fun confirmedRelevantTextCarriesProvenanceButPendingRestoreDoesNotExposeIt() {
        val seen = mutableListOf<String>()
        val context = MemoryContextComposition.Input(emptyList(), null, emptyList(), null)
        val confirmed = MemoryContextComposition.compose("orchard budget", listOf(fact), context,
            KnowledgeAuthority.Health()) { seen.addAll(it) }
        assertEquals(KnowledgeAuthority.Outcome.FOUND, confirmed.first)
        assertTrue(confirmed.second.contains(marker))
        assertTrue(seen.any { it.contains("fact:fixture") })
        seen.clear()
        val pending = MemoryContextComposition.compose("orchard budget", listOf(fact), context,
            KnowledgeAuthority.Health(restorePending = true)) { seen.addAll(it) }
        assertEquals(KnowledgeAuthority.Outcome.RESTORE_PENDING, pending.first)
        assertFalse(pending.second.contains(marker))
        assertTrue(seen.isEmpty())
    }
}
