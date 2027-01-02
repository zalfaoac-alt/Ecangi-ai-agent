package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeaningRowTest {
    private fun words(on: Boolean, here: Long, any: Boolean = false) = MeaningState(on, here, 200_000_000, 7, any)
        .words()

    @Test fun eachStateSaysWhatItCostsAndWhereItIs() {
        assertTrue("200" in words(false, 0))
        assertTrue(words(true, 50_000_000).let { "50" in it && "Wi-Fi" in it })
        assertFalse("Wi-Fi" in words(true, 50_000_000, any = true))
        assertTrue("7" in words(true, 200_000_000))
    }
}
