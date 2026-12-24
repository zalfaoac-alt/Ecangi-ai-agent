package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class ReliefWebAdapterTest {
    private fun json(type: String = "Job", status: String = "published",
        url: String = "https://reliefweb.int/job/7/test",
                     deadline: String = "2027-01-04T23:59:00+00:00", total: Int = 1): String =
        """{"count":1,"totalCount":$total,"data":[{"id":"7","fields":{"title":"Operations coordinator",
        "url":"$url","status":"$status","date":{"created":"2026-12-19T10:00:00+00:00","closing":"$deadline"},
        "source":[{"name":"Example Office"}],"country":[{"name":"Lebanon"}],"type":[{"name":"$type"}]}}]}"""

    @Test fun approvedAppnameIsRequiredBeforePreparingPublicSearch() {
        assertNull(ReliefWebAdapter.request(RadarConfig("Lebanon", "", recurring = false, notifications = false)))
        assertNull(ReliefWebAdapter.request(RadarConfig("Lebanon", "approved-id", recurring = false,
            notifications = false, approved = false)))
        val request = requireNotNull(ReliefWebAdapter.request(RadarConfig("Lebanon", "approved-id", false, false,
            approved = true)))
        assertEquals("https://api.reliefweb.int/v2/jobs", request.endpoint)
        assertEquals("Lebanon", JSONObject(request.body).getJSONObject("filter").getString("value"))
        assertEquals("list", JSONObject(request.body).getString("profile"))
    }

    @Test fun structuredPublishedNoticeUsesOfficialFieldsAndMissingCompensationStaysUnknown() {
        val result = ReliefWebAdapter.parse(json(), RADAR_NOW)
        val found = result as AcquisitionResult.Found
        val (notice, proof) = found.notices.single()
        val record = OpportunityRecord.assess(notice, proof,
            OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true))), RADAR_NOW)
        assertEquals(Verification.CONFIRMED, record.verification)
        assertEquals("Example Office", notice.organization)
        assertEquals("7", notice.officialId)
        assertEquals(NoticeCategory.VERIFIED_VACANCY, notice.category)
        assertNull(notice.compensation)
        assertEquals("2027-01-04T23:59:00Z", notice.deadline.toString())
    }

    @Test fun consultancyIsNotEmploymentAndUnknownTypesAreNotPromoted() {
        val consultancy = (ReliefWebAdapter.parse(json(type = "Consultancy"),
            RADAR_NOW) as AcquisitionResult.Found).notices.single().first
        assertEquals(NoticeCategory.CONSULTANCY, consultancy.category)
        val unknown = (ReliefWebAdapter.parse(json(type = "Unspecified"),
            RADAR_NOW) as AcquisitionResult.Found).notices.single().first
        assertEquals(NoticeOrigin.LEAD, unknown.origin)
    }

    @Test fun invalidSourceUrlAndUnpublishedItemDoNotEnterVerifiedRecords() {
        assertTrue((ReliefWebAdapter.parse(json(url = "https://evil.example/job/7"),
            RADAR_NOW) as AcquisitionResult.Found).notices.isEmpty())
        assertTrue((ReliefWebAdapter.parse(json(status = "draft"),
            RADAR_NOW) as AcquisitionResult.Found).notices.isEmpty())
    }

    @Test fun malformedRowDoesNotDiscardOtherVerifiedNotices() {
        val response = JSONObject(json())
        val data = response.getJSONArray("data")
        // One incomplete publisher item must not suppress a separate documented job.
        data.put(JSONObject().put("id", "8"))
        response.put("count", 2).put("totalCount", 2)
        val result = ReliefWebAdapter.parse(response.toString(), RADAR_NOW) as AcquisitionResult.Found
        assertEquals(listOf("7"), result.notices.map { it.first.officialId })
        assertTrue(result.moreAvailable)
        assertNull(result.nextOffset)
        assertEquals(SourceFailure.ACCESS_FAILED, result.failure)
        val (notice, proof) = result.notices.single()
        assertEquals(Verification.CONFIRMED, OpportunityRecord.assess(notice, proof,
            OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true))), RADAR_NOW).verification)
    }

    @Test fun mixedResponseReportsDegradedCoverageAndKeepsVerifiedOpportunity() {
        val response = JSONObject(json())
        response.getJSONArray("data").put(JSONObject().put("id", "8"))
        response.put("count", 2).put("totalCount", 2)
        val registry = OpportunitySourceRegistry(listOf(ReliefWebAdapter.policy(true)))
        val scan = OpportunityRadar(registry).scan(RadarScanRequest(listOf(ReliefWebAdapter.ID),
            emptyList(), 1, RADAR_NOW), { true }) { ReliefWebAdapter.parse(response.toString(), RADAR_NOW) }
        assertEquals(ScanState.DEGRADED, scan.state)
        assertTrue(scan.sourcesWithMore.isEmpty())
        assertEquals(mapOf(ReliefWebAdapter.ID to SourceFailure.ACCESS_FAILED), scan.unavailable)
        assertEquals(Verification.CONFIRMED, scan.records.single().verification)
        assertEquals("7", scan.newAlerts.single().notice.officialId)
    }

    @Test fun allMalformedRowsCannotBeReportedAsSuccessfulEmptySearch() {
        val malformed = """{"count":1,"totalCount":1,"data":[{"id":"8"}]}"""
        assertEquals(AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED),
            ReliefWebAdapter.parse(malformed, RADAR_NOW))
    }

    @Test fun refusedPublishedNoticeIsIncompleteCoverageButAWithdrawnOneIsNot() {
        val refused = ReliefWebAdapter.parse(json(url = "https://evil.example/job/7"), RADAR_NOW)
            as AcquisitionResult.Found
        assertEquals(SourceFailure.ACCESS_FAILED, refused.failure)
        assertTrue(refused.moreAvailable)
        assertNull(refused.nextOffset)
        assertEquals(1, refused.filteredRows)
        val withdrawn = ReliefWebAdapter.parse(json(status = "expired", url = "https://evil.example/job/7"),
            RADAR_NOW) as AcquisitionResult.Found
        assertNull(withdrawn.failure)
        assertEquals(false, withdrawn.moreAvailable)
        assertEquals(1, withdrawn.filteredRows)
    }

    @Test fun partialCoverageAndMalformedReceiptAreExplicit() {
        assertTrue((ReliefWebAdapter.parse(json(total = 3), RADAR_NOW) as AcquisitionResult.Found).moreAvailable)
        assertEquals(AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED),
            ReliefWebAdapter.parse("{\"error\":\"denied\"}", RADAR_NOW))
    }
}
