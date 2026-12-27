package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdviceTest {
    private fun incident(rule: String, vararg evidence: String) =
        Incident(rule, "c", rule, Incident.Severity.P2, "t", evidence = evidence.toList())

    @Test fun `the advice for a service follows what it answered last`() {
        val key = Advice.of(incident(ServiceRules.RULE, "fault=SERVER", "fault=KEY_REFUSED"))
        val each = Fault.entries.map { Advice.of(incident(ServiceRules.RULE, "fault=${it.name}")) }
        assertEquals(each[Fault.KEY_REFUSED.ordinal], key)
        assertEquals("a refused key, no balance, a limit and an outage need different steps", 4, each.toSet().size)
    }

    @Test fun `every rule has an advice and a fault in the code is left to a person`() {
        val general = Advice.of(incident("uncaught"))
        assertTrue(general.isNotBlank())
        listOf(DatabaseCheck.RULE, Findings.ROOM_RULE, "background-use", "unknown-outcome-left", "checks-stale",
            "low-memory").forEach {
            assertNotEquals(it, general, Advice.of(incident(it)))
        }
        (IntegrityRules.ALL.map { it.id } + "worker-failed" + "slow-start").forEach {
            assertTrue(Advice.of(incident(it)).isNotBlank()) }
    }
}
