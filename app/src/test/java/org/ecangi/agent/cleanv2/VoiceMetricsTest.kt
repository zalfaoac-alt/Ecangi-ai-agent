package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMetricsTest {
    @Test fun averagesAreRunningAverages() {
        assertEquals(100.0, VoiceMetrics.average(0.0, 0, 100.0), 0.0)
        assertEquals(150.0, VoiceMetrics.average(100.0, 1, 200.0), 0.0)
        assertEquals(200.0, VoiceMetrics.average(150.0, 2, 300.0), 0.0)
    }
}
