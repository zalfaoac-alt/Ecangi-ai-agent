package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRuntimeTest {
    @Test fun backgroundGenerationAndExplicitRecurrenceAreBothRequired() {
        val approved = RadarConfig("Lebanon", "registered", true, true, true)
        val state = RadarState(generation = 7, config = approved)
        assertTrue(RadarRuntime.canScan(state, 7, true))
        assertFalse(RadarRuntime.canScan(state, 6, true))
        assertFalse(RadarRuntime.canScan(state.copy(config = approved.copy(recurring = false)), 7, true))
        assertFalse(RadarRuntime.canScan(state.copy(config = approved.copy(approved = false)), null, false))
        assertFalse(RadarRuntime.canScan(RadarState(), null, false))
        assertTrue(RadarRuntime.canScan(state.copy(config = approved.copy(recurring = false)), null, false))
    }
}
