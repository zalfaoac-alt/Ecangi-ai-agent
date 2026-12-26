package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ExperimentTest {
    @Test fun `the same seed repeats the trial and both sides meet the same chance`() = runBlocking {
        val e = PairedSimulation { r, changed -> r.nextDouble() / 2 + if (changed) 0.1 else 0.0 }
        assertEquals(e.trial(7), e.trial(7))
        assertNotEquals(e.trial(7), e.trial(8))
        repeat(20) { assertEquals(0.1, e.trial(it.toLong()).gain, 1e-12) }
    }

    @Test fun `a score outside the scale is not a valid trial`() {
        assertFalse(Trial(1.2, 0.0).valid)
        assertFalse(Trial(0.5, Double.NaN).valid)
    }
}
