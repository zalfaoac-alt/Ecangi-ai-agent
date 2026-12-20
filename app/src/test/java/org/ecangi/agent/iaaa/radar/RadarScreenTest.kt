package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarScreenTest {
    @Test fun partialCoverageIsVisibleInBothSupportedLanguages() {
        val state = RadarState(lastScanState = ScanState.DEGRADED, sourcesWithMore = setOf("source"))
        assertTrue(radarScanLabel(state, true).contains("لم تُقرأ"))
        assertTrue(radarScanLabel(state, false).contains("non lus"))
        assertFalse(radarScanLabel(state, true).contains("اكتمل"))
    }
}
