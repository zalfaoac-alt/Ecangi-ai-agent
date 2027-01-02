package org.ecangi.agent.iaaa.selfcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.ecangi.agent.iaaa.selfcheck.AuditRegressionRegistry.Cohort

class AuditRegressionRegistryTest {
    @Test fun stopHasTheVerifiedHistoricalDenominatorAndDeduplicatesNewObservations() {
        val entry = AuditRegressionRegistry.stopLateAnswer
        assertEquals(AuditRegressionRegistry.State.KNOWN_INTERMITTENT, entry.state)
        assertEquals(1 to 53, entry.occurrences())
        val future = Cohort("future-run/API34/attempt1", 1, 1)
        assertEquals(2 to 54, entry.occurrences(listOf(future, future)))
        assertEquals(1 to 53, entry.occurrences())
    }

    @Test fun inconsistentEvidenceCannotChangeTheBaseline() {
        val entry = AuditRegressionRegistry.stopLateAnswer
        val existing = entry.baseline.first()
        assertThrows(IllegalArgumentException::class.java) {
            entry.occurrences(listOf(existing.copy(failures = 0)))
        }
    }
}
