package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class OpportunityRecordTest {
    @Test fun officialNoticeKeepsSourceAndDoesNotInventMissingFields() {
        val record = radarRecord()
        assertEquals(Verification.CONFIRMED, record.verification)
        assertEquals(NoticeCategory.VERIFIED_VACANCY, record.notice.category)
        assertNull(record.notice.compensation)
        assertNull(record.notice.applicationMethod)
        assertEquals(Opening.UNKNOWN, record.opening(RADAR_NOW))
        assertEquals("https://jobs.example/notice/7", record.evidence.single().url)
    }

    @Test fun uncertainLeadCannotBecomeVerifiedVacancyEvenWithAnOfficialLink() {
        val record = radarRecord(notice = radarNotice().copy(origin = NoticeOrigin.LEAD))
        assertEquals(Verification.UNVERIFIED, record.verification)
        assertNotEquals(NoticeCategory.VERIFIED_VACANCY, record.notice.category)
        assertEquals(Opening.UNKNOWN, record.opening(RADAR_NOW))
    }

    @Test fun programmeAnnouncementIsSignalNotRecruitment() {
        val record = radarRecord(notice = radarNotice().copy(category = NoticeCategory.EMERGING_SIGNAL))
        assertEquals(Verification.CONFIRMED, record.verification)
        assertEquals(NoticeCategory.EMERGING_SIGNAL, record.notice.category)
        assertEquals(Opening.NOT_APPLICABLE, record.opening(RADAR_NOW))
    }

    @Test fun expiredAndUnknownDeadlinesAreNotOpen() {
        assertEquals(Opening.EXPIRED, radarRecord(notice = radarNotice().copy(deadline = RADAR_NOW)).opening(RADAR_NOW))
        assertEquals(Opening.OPEN,
            radarRecord(notice = radarNotice().copy(deadline = RADAR_NOW.plusSeconds(60))).opening(RADAR_NOW))
        assertEquals(Opening.UNKNOWN, radarRecord().opening(RADAR_NOW))
    }

    @Test fun companyOnlyTenderIsNeverAdvertisedAsIndividualEmployment() {
        val record = radarRecord(notice = radarNotice().copy(category = NoticeCategory.TENDER,
            audience = Audience.ORGANIZATION))
        assertEquals(NoticeCategory.TENDER, record.notice.category)
        assertEquals(Audience.ORGANIZATION, record.notice.audience)
        val contradiction = radarRecord(notice = radarNotice().copy(audience = Audience.ORGANIZATION))
        assertNotEquals(NoticeCategory.VERIFIED_VACANCY, contradiction.notice.category)
    }

    @Test fun unmatchedQuoteOrFutureRetrievalCannotConfirmANotice() {
        assertNotEquals(Verification.CONFIRMED,
            radarRecord(evidence = radarEvidence().copy(quote = "invented")).verification)
        assertNotEquals(Verification.CONFIRMED,
            radarRecord(evidence = radarEvidence().copy(observedAt = RADAR_NOW.plusSeconds(1))).verification)
    }

    @Test fun malformedOrCrossDomainReceiptCannotConfirmANotice() {
        listOf("https://jobs.example.evil/notice/7", "https://jobs.example@evil.example/notice",
            "http://jobs.example/notice", "https://jobs.example:8443/notice").forEach { url ->
            assertNotEquals(Verification.CONFIRMED,
                radarRecord(evidence = radarEvidence().copy(url = url)).verification)
        }
    }
}

internal val RADAR_NOW: Instant = Instant.parse("2026-12-20T12:00:00Z")
internal fun radarPolicy(id: String = "jobs", publisher: String = "Example Office",
                         permission: SourcePermission = SourcePermission.VERIFIED,
                         approvalRequired: Boolean = false, approved: Boolean = false) =
    SourcePolicy(id, publisher, setOf("jobs.example"), AcquisitionMethod.API, permission,
        official = true, approvalRequired = approvalRequired, approved = approved)

internal fun radarNotice() = OpportunityNotice("Example Office", "7", NoticeCategory.VERIFIED_VACANCY,
    "Operations coordinator", "Example City", RADAR_NOW.minusSeconds(3600), null, Audience.INDIVIDUAL,
    null, null, NoticeOrigin.STRUCTURED_OFFICIAL)

internal fun radarEvidence(notice: OpportunityNotice = radarNotice()) = SourceEvidence(
    "jobs", "receipt-1", "https://jobs.example/notice/7",
    notice.title, "Published notice: ${notice.title}", RADAR_NOW.minusSeconds(5), 200, notice)

internal fun radarRecord(notice: OpportunityNotice = radarNotice(), evidence: SourceEvidence = radarEvidence(notice),
                         policy: SourcePolicy = radarPolicy(), now: Instant = RADAR_NOW) =
    OpportunityRecord.assess(notice, evidence, OpportunitySourceRegistry(listOf(policy)), now)
