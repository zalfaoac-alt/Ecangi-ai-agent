package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Boundary
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Comparison
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Factor
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Intervention
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Status
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Witness
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Case
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Setting
import org.ecangi.agent.iaaa.selfcheck.AuditControlledTrials.Trial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AuditDiagnosisTest {
    private suspend fun mathPairs() = List(2) { i ->
        Comparison(i + 1, Trial.run(Case.ARITHMETIC, Setting.WRONG_MAPPING),
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING))
    }

    private fun judge(pairs: List<Comparison>, factor: Factor = Factor.OPERATION_MAPPING,
                      witness: Witness = pairs.first().before.witness()) =
        AuditDiagnosis.assess(witness, true, Intervention(setOf(factor), pairs))

    @Test fun repeatedIsolatedReversalsVerifyOnlyTheTestedFactor() = runBlocking {
        assertEquals(Status.VERIFIED, judge(mathPairs()))
    }

    @Test fun multiFactorOrMismatchedComparisonLocalizesWithoutVerifying() = runBlocking {
        val pairs = mathPairs()
        val witness = pairs.first().before.witness()
        assertEquals(Status.LOCALIZED, AuditDiagnosis.assess(witness, true,
            Intervention(setOf(Factor.OPERATION_MAPPING, Factor.PROVIDER), pairs)))
        assertEquals(Status.LOCALIZED, judge(listOf(pairs[0], pairs[0])))
        assertEquals(Status.LOCALIZED, judge(pairs, witness = Witness(2, Boundary.INTENT_MAPPING)))
        assertEquals(Status.LOCALIZED, judge(listOf(pairs[0], pairs[1].copy(after =
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, omitSnapshot = true)))))
    }

    @Test fun passingInterventionMustMatchTheObservedBoundary() = runBlocking {
        val pairs = mathPairs()
        for (factor in listOf(Factor.PROVIDER, Factor.STORAGE, Factor.INPUT_STATE, Factor.LIFECYCLE)) {
            assertEquals(Status.LOCALIZED, judge(pairs, factor))
        }
        val storage = List(2) { i ->
            Comparison(i + 1, Trial.run(Case.STORAGE, Setting.STORAGE_BLOCKED),
                Trial.run(Case.STORAGE, Setting.STORAGE_AVAILABLE))
        }
        assertEquals(Status.VERIFIED, judge(storage, Factor.STORAGE))
    }

    @Test fun providerAndToolDispatchInterventionsCannotVerifyEachOthersBoundary() = runBlocking {
        val provider = List(2) { i ->
            Comparison(i + 1, Trial.run(Case.PROVIDER, Setting.PROVIDER_OFFLINE),
                Trial.run(Case.PROVIDER, Setting.PROVIDER_AVAILABLE))
        }
        val dispatch = List(2) { i ->
            Comparison(i + 1, Trial.run(Case.DISPATCH, Setting.DISPATCH_BLOCKED),
                Trial.run(Case.DISPATCH, Setting.DISPATCH_ALLOWED))
        }
        assertEquals(Status.LOCALIZED, judge(provider, Factor.TOOL_DISPATCH))
        assertEquals(Status.LOCALIZED, judge(dispatch, Factor.PROVIDER))
        assertEquals(Status.VERIFIED, judge(provider, Factor.PROVIDER))
        assertEquals(Status.VERIFIED, judge(dispatch, Factor.TOOL_DISPATCH))
        assertEquals(Status.LOCALIZED, judge(dispatch, Factor.INPUT_STATE))
        assertEquals(Status.LOCALIZED, AuditDiagnosis.assess(dispatch.first().before.witness(), true))
    }

    @Test fun conditionsAreDerivedFromRecordedTrialsAndMissingConditionsPreventVerification() = runBlocking {
        val pairs = mathPairs()
        val first = pairs[0]
        val second = pairs[1]
        val traces = pairs.flatMap { listOf(it.before, it.after) }
        assertEquals(4, traces.map { it.turn }.toSet().size)
        assertEquals(true, traces.all { it.sealedEvidence() })
        for (trace in traces) println("synthetic trace=${trace.turn} sealed=${trace.sealedEvidence()} " +
            "oracle_digest=${trace.conditions?.values?.get(AuditControlledTrials.Condition.ORACLE)} verdict=${trace.oracle}")
        assertEquals(Status.VERIFIED, judge(pairs))
        val changedSeed = 102
        val changedUnknown = Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, seed = changedSeed, omitSeed = true)
        assertNotEquals(first.after.controlledSeed, changedUnknown.controlledSeed)
        val beforeUnknown = Trial.run(Case.ARITHMETIC, Setting.WRONG_MAPPING, omitSeed = true)
        assertEquals(Status.LOCALIZED, judge(listOf(first, second.copy(after = changedUnknown))))
        assertEquals(false, beforeUnknown.conditions?.agreesWith(requireNotNull(changedUnknown.conditions)))
        assertEquals(Status.LOCALIZED, judge(listOf(first,
            second.copy(before = beforeUnknown, after = changedUnknown))))
        for (after in listOf(
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, seed = changedSeed),
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, oracleLeft = 18),
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING, omitSnapshot = true),
            Trial.run(Case.ARITHMETIC, Setting.WRONG_MAPPING)
        )) assertEquals(Status.LOCALIZED, judge(listOf(first, second.copy(after = after))))
        assertEquals(Status.LOCALIZED, judge(listOf(first, first.copy(trial = 2))))
        assertEquals(Status.LOCALIZED, judge(listOf(first, second.copy(before =
            Trial.run(Case.ARITHMETIC, Setting.CORRECT_MAPPING)))))
    }

    @Test fun hypothesisAndMissingEvidenceAreDistinct() {
        assertEquals(Status.HYPOTHESIS, AuditDiagnosis.assess(null, true))
        assertEquals(Status.INSUFFICIENT_EVIDENCE, AuditDiagnosis.assess(null, false))
    }
}
