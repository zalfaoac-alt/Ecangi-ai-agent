package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpportunitySourceRegistryTest {
    @Test fun prohibitedUnknownAndUnapprovedSourcesAreUnavailable() {
        val registry = OpportunitySourceRegistry(listOf(
            radarPolicy("blocked", permission = SourcePermission.PROHIBITED),
            radarPolicy("unknown", permission = SourcePermission.UNKNOWN),
            radarPolicy("unapproved", approvalRequired = true),
            radarPolicy("approved", approvalRequired = true, approved = true)))
        assertFalse(registry.canAcquire("blocked"))
        assertFalse(registry.canAcquire("unknown"))
        assertFalse(registry.canAcquire("unapproved"))
        assertFalse(registry.canAcquire("absent"))
        assertTrue(registry.canAcquire("approved"))
    }

    @Test fun registryDoesNotTrustAReceiptFromAnotherPublisher() {
        val registry = OpportunitySourceRegistry(listOf(radarPolicy(publisher = "Other publisher")))
        assertFalse(registry.confirms(radarNotice(), radarEvidence(), RADAR_NOW))
    }

    @Test fun nonOfficialAlertCannotElevateAClaimEvenWhenAcquisitionAllowed() {
        val registry = OpportunitySourceRegistry(listOf(radarPolicy().copy(official = false,
            method = AcquisitionMethod.GMAIL)))
        assertTrue(registry.canAcquire("jobs"))
        assertFalse(registry.confirms(radarNotice(), radarEvidence(), RADAR_NOW))
    }

    @Test fun nonSuccessfulEmptyAndTitlelessEvidenceAreNotConfirmation() {
        val registry = OpportunitySourceRegistry(listOf(radarPolicy()))
        for (receipt in listOf(radarEvidence().copy(httpStatus = 404),
            radarEvidence().copy(quote = ""), radarEvidence().copy(quote = "Different item",
                rawText = "Different item"))) {
            assertFalse(registry.confirms(radarNotice(), receipt, RADAR_NOW))
        }
    }
    @Test fun matchingTitleDoesNotAuthorizeInventedDeadlineCompensationOrCategory() {
        val registry = OpportunitySourceRegistry(listOf(radarPolicy()))
        val authentic = radarNotice()
        val receipt = radarEvidence()
        listOf(authentic.copy(deadline = RADAR_NOW.plusSeconds(100)),
            authentic.copy(compensation = "invented amount"),
            authentic.copy(category = NoticeCategory.TENDER),
            authentic.copy(applicationMethod = "invented contact")).forEach {
            assertFalse(registry.confirms(it, receipt, RADAR_NOW))
        }
    }
}
