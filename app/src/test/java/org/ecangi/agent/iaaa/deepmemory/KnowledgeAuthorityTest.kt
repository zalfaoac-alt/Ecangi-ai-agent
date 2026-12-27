package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Health
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** KnowledgeAuthority's ranking, labels and outcomes (the integrated cases are in C3AuthorityTest). */
class KnowledgeAuthorityTest {
    private fun fact(status: FactStore.Status, source: String) =
        FactStore.Fact("x", "t", FactStore.Kind.FACT, 1, 1, source = source, status = status)

    @Test fun theOwnersConfirmedWordsRankFirstAndModelInferenceLast() {
        val ranked = listOf(
            fact(FactStore.Status.CONFIRMED, "owner"), fact(FactStore.Status.CONFIRMED, "chat"),
            fact(FactStore.Status.PROVISIONAL, "chat"), fact(FactStore.Status.PROVISIONAL, "model"),
            fact(FactStore.Status.CONTRADICTED, "owner"), fact(FactStore.Status.SUPERSEDED, "owner"))
        assertEquals(ranked, ranked.sortedByDescending { KnowledgeAuthority.authority(it) })
        assertEquals("unverified: model inference", KnowledgeAuthority.label(
            fact(FactStore.Status.PROVISIONAL, "model")))
    }

    @Test fun theOutcomeFollowsHealthBeforeContent() {
        val confirmed = listOf(fact(FactStore.Status.CONFIRMED, "owner"))
        assertEquals(Outcome.RESTORE_PENDING, KnowledgeAuthority.outcome(
            Health(restorePending = true, unavailable = true), confirmed, false, false))
        assertEquals(Outcome.UNAVAILABLE, KnowledgeAuthority.outcome(Health(unavailable = true), confirmed, false,
            false))
        assertEquals(Outcome.CORRUPTED, KnowledgeAuthority.outcome(Health(corrupted = true), confirmed, true, false))
        assertEquals(Outcome.CONFLICT, KnowledgeAuthority.outcome(Health(), confirmed, true, false))
        assertEquals(Outcome.FOUND, KnowledgeAuthority.outcome(Health(), confirmed, false, false))
        assertEquals(Outcome.NOT_FOUND, KnowledgeAuthority.outcome(Health(), emptyList(), false, false))
        assertTrue(KnowledgeAuthority.status(Outcome.NOT_FOUND, Health()).startsWith("MEMORY STATUS: NOT_FOUND"))
    }
}
