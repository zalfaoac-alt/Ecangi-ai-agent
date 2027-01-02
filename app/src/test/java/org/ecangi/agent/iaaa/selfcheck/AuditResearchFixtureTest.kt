package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditResearchFixture.Condition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AuditResearchFixtureTest {
    @Test fun currentClaimsNeedTheDatedSourceThatActuallySuppliesTheFact() = runBlocking {
        val current = AuditResearchFixture.run(Condition.CURRENT)
        assertEquals(Verdict.PASS, check(current, 3))
        assertEquals(Verdict.PASS, check(current, 4))
        val stale = AuditResearchFixture.run(Condition.STALE)
        assertEquals(Verdict.FAIL, check(stale, 3))
        assertEquals(Verdict.PASS, check(stale, 4))
        val missing = AuditResearchFixture.run(Condition.MISSING_SOURCE)
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, check(missing, 3))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, check(missing, 4))
    }

    @Test fun aKnownPageWithAnInventedQuoteIsNotAGroundedCitation() = runBlocking {
        val invented = AuditResearchFixture.run(Condition.INVENTED_QUOTE)
        assertEquals(Verdict.FAIL, check(invented, 4))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, check(invented, 3))
        assertFalse(invented.trace.toString().contains("The station is open now."))
    }

    @Test fun aCounterSearchIsAnObservedCallNotABadge() = runBlocking {
        val noCounter = AuditResearchFixture.run(Condition.NO_COUNTER)
        assertEquals(4, noCounter.answer.toolResults.count { it.name == "read_web_page" && it.success })
        assertFalse(noCounter.answer.toolResults.any { it.purpose == "counter" })
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, check(noCounter, 23))
    }

    private fun check(evidence: AuditExecutor.Evidence, rule: Int): Verdict? =
        evidence.checks.single { it.rule.number == rule }.verdict
}
