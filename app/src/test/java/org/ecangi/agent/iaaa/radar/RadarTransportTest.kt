package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import okio.Buffer

class RadarTransportTest {
    @Test fun preparedRequestCannotRedirectPrivateProfileToAnArbitraryHost() {
        val transport = RadarTransport()
        val config = RadarConfig("Lebanon", "registered&other=secret", false, false, true)
        val request = requireNotNull(transport.request(config))
        assertEquals("api.reliefweb.int", request.url.host)
        assertEquals("/v2/jobs", request.url.encodedPath)
        assertEquals("registered&other=secret", request.url.queryParameter("appname"))
        assertEquals(setOf("appname"), request.url.queryParameterNames)
        assertEquals("POST", request.method)
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        assertFalse(buffer.readUtf8().contains(config.appName))
        assertNull(transport.request(config.copy(approved = false)))
    }

    private fun page(offset: Int, total: Int, malformed: Boolean = false,
        filtered: Boolean = false): AcquisitionResult {
        val size = minOf(100, total - offset)
        val data = JSONArray()
        repeat(size) { index ->
            val id = offset + index + 1
            val fields = JSONObject().put("title", "Opportunity $id")
                .put("url", "https://reliefweb.int/job/$id/test")
                .put("status", if (filtered && index == 0) "draft" else "published")
                .put("date", JSONObject().put("created", "2026-12-19T10:00:00Z")
                    .put("closing", "2027-01-04T23:59:00Z"))
                .put("type", JSONArray().put(JSONObject().put("name", "Job")))
            data.put(JSONObject().put("id", id).apply {
                if (!malformed || index != 0) put("fields", fields)
            })
        }
        val response = JSONObject().put("count", size).put("totalCount", total).put("data", data)
        return ReliefWebAdapter.parse(response.toString(), RADAR_NOW, offset)
    }

    @Test fun productionPaginationLoopCollectsAndVerifiesAll130Rows() {
        val offsets = mutableListOf<Int>()
        val registry = OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true)))
        val scan = OpportunityRadar(registry).scan(
            RadarScanRequest(listOf(ReliefWebAdapter.ID), emptyList(), 1, RADAR_NOW), { true }) {
            RadarTransport().acquirePages({ true }) { offset ->
                offsets += offset
                page(offset, 130)
            }
        }
        assertEquals(listOf(0, 100), offsets)
        assertEquals(ScanState.COMPLETE, scan.state)
        assertEquals((1..130).map(Int::toString).toSet(), scan.records.map { it.notice.officialId }.toSet())
        assertTrue(scan.records.all { it.verification == Verification.CONFIRMED })
    }

    @Test fun failedSecondPageKeepsVerifiedFirstPageAndReportsMissingCoverage() {
        val registry = OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true)))
        val scan = OpportunityRadar(registry).scan(
            RadarScanRequest(listOf(ReliefWebAdapter.ID), emptyList(), 1, RADAR_NOW), { true }) {
            RadarTransport().acquirePages({ true }) { offset ->
                if (offset == 0) page(offset, 130) else throw java.io.IOException("fixture failure")
            }
        }
        assertEquals(100, scan.records.size)
        assertTrue(scan.records.all { it.verification == Verification.CONFIRMED })
        assertEquals(ScanState.DEGRADED, scan.state)
        assertEquals(setOf(ReliefWebAdapter.ID), scan.sourcesWithMore)
        assertEquals(SourceFailure.ACCESS_FAILED, scan.unavailable[ReliefWebAdapter.ID])
    }

    @Test fun malformedAndFilteredRowsDoNotPretendThatAnotherPageExists() {
        val offsets = mutableListOf<Int>()
        val bad = RadarTransport().acquirePages({ true }) { offset ->
            offsets += offset
            page(offset, 3, malformed = true)
        } as AcquisitionResult.Found
        assertEquals(listOf(0), offsets)
        assertEquals(2, bad.notices.size)
        assertNull(bad.nextOffset)
        assertEquals(SourceFailure.ACCESS_FAILED, bad.failure)
        assertTrue(bad.moreAvailable)
        val filtered = RadarTransport().acquirePages({ true }) { offset ->
            page(offset, 3, filtered = true)
        } as AcquisitionResult.Found
        assertEquals(2, filtered.notices.size)
        assertEquals(1, filtered.filteredRows)
        assertFalse(filtered.moreAvailable)
        assertNull(filtered.failure)
    }

    @Test fun stopBetweenPagesCannotCommitFirstPageAndCapIsExplicit() {
        var active = true
        val registry = OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true)))
        val stopped = OpportunityRadar(registry).scan(
            RadarScanRequest(listOf(ReliefWebAdapter.ID), emptyList(), 1, RADAR_NOW), { active }) {
            RadarTransport().acquirePages({ active }) { offset ->
                assertEquals(0, offset)
                page(offset, 130).also { active = false }
            }
        }
        assertEquals(ScanState.STOPPED, stopped.state)
        assertTrue(stopped.records.isEmpty())
        assertTrue(stopped.newAlerts.isEmpty())
        val bounded = RadarTransport().acquirePages({ true }) { offset ->
            page(offset, 1001)
        } as AcquisitionResult.Found
        assertEquals(1000, bounded.notices.size)
        assertEquals(1000, bounded.nextOffset)
        assertTrue(bounded.moreAvailable)
    }
}
