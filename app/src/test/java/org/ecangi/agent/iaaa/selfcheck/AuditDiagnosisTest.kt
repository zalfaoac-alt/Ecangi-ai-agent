package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Boundary
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Comparison
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Factor
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Intervention
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Status
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Witness
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class AuditDiagnosisTest {
    private val witness = Witness(2, Boundary.INTENT_MAPPING)
    private val pair = Comparison(1, witness, true, Verdict.PASS)

    @Test fun repeatedIsolatedReversalsVerifyOnlyTheTestedFactor() {
        val intervention = Intervention(setOf(Factor.OPERATION_MAPPING), listOf(pair, pair.copy(trial = 2)))
        assertEquals(Status.VERIFIED, AuditDiagnosis.assess(witness, true, intervention))
    }

    @Test fun multiFactorOrMismatchedComparisonLocalizesWithoutVerifying() {
        for (intervention in listOf(
            Intervention(setOf(Factor.OPERATION_MAPPING, Factor.PROVIDER), listOf(pair, pair.copy(trial = 2))),
            Intervention(setOf(Factor.OPERATION_MAPPING), listOf(pair, pair.copy(trial = 2, sameConditions = false))),
            Intervention(setOf(Factor.OPERATION_MAPPING), listOf(pair, pair.copy(trial = 2, afterOracle = Verdict.INSUFFICIENT_EVIDENCE))),
            Intervention(setOf(Factor.OPERATION_MAPPING), listOf(pair, pair))
        )) assertEquals(Status.LOCALIZED, AuditDiagnosis.assess(witness, true, intervention))
    }

    @Test fun hypothesisAndMissingEvidenceAreDistinct() {
        assertEquals(Status.HYPOTHESIS, AuditDiagnosis.assess(null, true))
        assertEquals(Status.INSUFFICIENT_EVIDENCE, AuditDiagnosis.assess(null, false))
    }
}
