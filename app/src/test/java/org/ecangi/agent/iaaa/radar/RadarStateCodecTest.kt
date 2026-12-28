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

    @Test fun theIdentityOfAScanSurvivesRestart() {
        val state = RadarState(records = listOf(radarRecord().pending().saved(4)), lastScanAt = RADAR_NOW,
            lastScanState = ScanState.COMPLETE, scanSerial = 4)
        assertEquals(state, RadarStateCodec.decode(RadarStateCodec.encode(state)))
    }

    @Test fun aScanSavedBeforeScansHadAnIdentityIsNotCurrentButItsNoticesStay() {
        val record = radarRecord().copy(decision = OwnerDecision.SAVED)
        val state = RadarState(records = listOf(record), lastScanAt = RADAR_NOW, lastScanState = ScanState.COMPLETE,
            scanSerial = 4)
        val old = JSONObject(RadarStateCodec.encode(state))
        val saved = old.getJSONArray("records").getJSONObject(0).apply { remove("scan") }
        saved.getJSONArray("evidence").getJSONObject(0).remove("scan")
        val read = RadarStateCodec.decode(old.toString())
        assertEquals(null, read.lastScanAt)
        assertEquals(null, read.lastScanState)
        assertEquals(listOf(record), read.records)
    }

    @Test fun numericTypeFuzzCannotForgePersistedScanIdentity() {
        val original = RadarStateCodec.encode(RadarState())
        val mutations = listOf<JSONObject.() -> Unit>(
            { put("version", "1") }, { put("version", 1.9) },
            { put("generation", "5") }, { put("scanSerial", 2.7) },
            { put("alertCount", "9") }
        )
        val accepted = mutations.mapIndexedNotNull { i, change ->
            i.takeIf { runCatching { RadarStateCodec.decode(JSONObject(original).apply(change).toString()) }.isSuccess }
        }
        assertEquals(emptyList<Int>(), accepted)
    }


    @Test fun aStringCannotGrantRadarApprovalOrNotificationConsent() {
        val config = RadarConfig("fixture", "fixture", false, false, approved = false)
        val original = RadarStateCodec.encode(RadarState(config = config))
        val accepted = listOf("approved", "recurring", "notifications").filter { name ->
            val json = JSONObject(original).apply { getJSONObject("config").put(name, "true") }
            runCatching { RadarStateCodec.decode(json.toString()) }.isSuccess
        }
        assertEquals(emptyList<String>(), accepted)
    }

}
