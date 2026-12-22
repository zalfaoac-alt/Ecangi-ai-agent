package org.ecangi.agent.iaaa.radar

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RadarStateCodecTest {
    @Test fun missingConsentFieldAndUnsupportedVersionAreNotEmptyState() {
        val original = RadarStateCodec.encode(RadarState())
        val missing = JSONObject(original).apply { remove("config") }
        assertThrows(Exception::class.java) { RadarStateCodec.decode(missing.toString()) }
        val future = JSONObject(original).put("version", 99)
        assertThrows(Exception::class.java) { RadarStateCodec.decode(future.toString()) }
    }

    @Test fun degradedSourceCoverageSurvivesRestart() {
        val state = RadarState(lastScanState = ScanState.DEGRADED,
            unavailable = mapOf("source" to SourceFailure.ACCESS_FAILED), sourcesWithMore = setOf("another"))
        assertEquals(state, RadarStateCodec.decode(RadarStateCodec.encode(state)))
    }
}
