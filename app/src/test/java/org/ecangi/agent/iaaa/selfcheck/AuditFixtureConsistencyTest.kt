package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class AuditFixtureConsistencyTest {
    @Test fun compareClassifiesExactFixtureValuesOnly() {
        fun assess(vararg values: String?) = AuditFixtureConsistency.compare(values.map { it?.let(::BigInteger) })
        assertEquals(AuditFixtureConsistency.Signal.SAME_EXACT_VALUE, assess("357", "357"))
        assertEquals(AuditFixtureConsistency.Signal.DIFFERENT_VALUES, assess("357", "38"))
        assertEquals(AuditFixtureConsistency.Signal.INSUFFICIENT_EVIDENCE, assess("357", null))
        assertEquals(AuditFixtureConsistency.Signal.INSUFFICIENT_EVIDENCE, assess("357"))
    }
}
