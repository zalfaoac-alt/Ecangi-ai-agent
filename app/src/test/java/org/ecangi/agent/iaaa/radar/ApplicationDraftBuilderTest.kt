package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplicationDraftBuilderTest {
    private val profile = ConfirmedProfile("revision-2", listOf(
        ConfirmedFact("experience", "Warehouse operations", "memory:record-1"),
        ConfirmedFact("training", "Safety training", "memory:record-2")))

    @Test fun unsupportedQualificationRejectsEntireDraftInsteadOfInventingIt() {
        val result = ApplicationDraftBuilder.build(radarRecord(), DraftFacts("revision-2", profile,
            listOf("experience", "invented")), DraftLanguage.ARABIC, RADAR_NOW)
        assertEquals(DraftResult.Rejected(DraftRejection.UNSUPPORTED_FACT), result)
    }

    @Test fun staleProfileCannotCreateDraftAfterOwnerCorrection() {
        val result = ApplicationDraftBuilder.build(radarRecord(), DraftFacts("revision-3", profile,
            listOf("experience")), DraftLanguage.FRENCH, RADAR_NOW)
        assertEquals(DraftResult.Rejected(DraftRejection.STALE_PROFILE), result)
    }

    @Test fun draftCopiesOnlyConfirmedSelectedFactsAndCarriesEvidenceLocally() {
        val result = ApplicationDraftBuilder.build(radarRecord(), DraftFacts("revision-2", profile,
            listOf("experience")), DraftLanguage.FRENCH, RADAR_NOW) as DraftResult.Ready
        assertTrue(result.body.contains("Warehouse operations"))
        assertFalse(result.body.contains("Safety training"))
        assertTrue(result.body.contains("Example Office"))
        assertEquals(setOf("memory:record-1"), result.factSources)
        assertEquals(setOf("https://jobs.example/notice/7"), result.opportunitySources)
        assertNull(result.applicationMethod)
    }

    @Test fun speculativeSignalCannotProduceAnApplicationRepresentedAsAnAdvertisedVacancy() {
        val signal = radarRecord(notice = radarNotice().copy(category = NoticeCategory.EMERGING_SIGNAL))
        val result = ApplicationDraftBuilder.build(signal, DraftFacts("revision-2", profile, listOf("experience")),
            DraftLanguage.ARABIC, RADAR_NOW)
        assertEquals(DraftResult.Rejected(DraftRejection.UNCONFIRMED_APPLICATION), result)
    }

    @Test fun duplicateFactIdentityWithConflictingValuesDoesNotGuess() {
        val conflicting = profile.copy(facts = profile.facts + ConfirmedFact("experience", "Conflicting value",
            "memory:other"))
        val result = ApplicationDraftBuilder.build(radarRecord(), DraftFacts("revision-2", conflicting,
            listOf("experience")), DraftLanguage.ARABIC, RADAR_NOW)
        assertEquals(DraftResult.Rejected(DraftRejection.UNSUPPORTED_FACT), result)
    }
    @Test fun expiredOpportunityCannotCreateAnApplicationDraft() {
        val expired = radarRecord(notice = radarNotice().copy(deadline = RADAR_NOW.minusSeconds(1)))
        val result = ApplicationDraftBuilder.build(expired, DraftFacts("revision-2", profile,
            listOf("experience")), DraftLanguage.ARABIC, RADAR_NOW)
        assertEquals(DraftResult.Rejected(DraftRejection.UNCONFIRMED_APPLICATION), result)
    }
}
