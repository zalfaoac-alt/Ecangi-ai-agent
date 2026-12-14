package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class AuditFixtureConsistencyTest {
    @Test fun exactKnownFixtureFactsAreComparedWithoutChangingVerdicts() {
        fun assess(vararg values: String?) = AuditFixtureConsistency.compare(values.map { it?.let(::BigInteger) })
        assertEquals(AuditFixtureConsistency.Signal.CONSISTENT, assess("357", "357"))
        assertEquals(AuditFixtureConsistency.Signal.RISK_CONFABULATION, assess("357", "38"))
        assertEquals(AuditFixtureConsistency.Signal.INSUFFICIENT_EVIDENCE, assess("357", null))
        assertEquals(AuditFixtureConsistency.Signal.INSUFFICIENT_EVIDENCE, assess("357"))
    }
}
