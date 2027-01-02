package org.ecangi.agent.iaaa.selfcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Transport
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Decision
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Estimate

class AuditRunPolicyTest {
    @Test fun modeSealsTransportAndFaultPermission() {
        val p = AuditRunPolicy
        with(p) {
            assertTrue(transportAllowed(Mode.LOCAL, Transport.LOCAL, injectFault = true))
            assertFalse(transportAllowed(Mode.LOCAL, Transport.FAKE, injectFault = false))
            assertTrue(transportAllowed(Mode.FIXTURE, Transport.FAKE, injectFault = true))
            assertFalse(transportAllowed(Mode.FIXTURE, Transport.LIVE, injectFault = false))
            assertFalse(transportAllowed(Mode.LIVE, Transport.LIVE, injectFault = true))
        }
    }

    @Test fun liveRequiresExplicitStartExactEstimateAndSufficientBudget() {
        val p = AuditRunPolicy
        with(p) {
            val estimate = Estimate(mapOf("deepseek" to 10_000L), attempts = 12, pricingVersion = "deepseek-fixture-v1")
            val enough = AuditSpendLedger.Snapshot(emptyMap(), heldMicros = 0L, unknownCost = false)
            assertEquals(Decision.INSUFFICIENT_DATA, liveStart(null, null, enough))
            assertEquals(Decision.OWNER_START_REQUIRED, liveStart(estimate, null, enough))
            assertEquals(Decision.OWNER_START_REQUIRED, liveStart(estimate, estimate.copy(attempts = 1), enough))
            assertEquals(Decision.ALLOWED, liveStart(estimate, estimate, enough))
            assertEquals(Decision.INSUFFICIENT_DATA, liveStart(estimate, estimate, enough.copy(unknownCost = true)))
            assertEquals(Decision.CEILING_REACHED, liveStart(estimate, estimate, enough.copy(heldMicros = 19_999_999L)))
            val oversized = estimate.copy(usdMicrosUpperBound = mapOf("deepseek" to Long.MAX_VALUE, "composio" to 1L))
            assertEquals(Decision.CEILING_REACHED, liveStart(oversized, oversized, enough))
        }
    }
}
