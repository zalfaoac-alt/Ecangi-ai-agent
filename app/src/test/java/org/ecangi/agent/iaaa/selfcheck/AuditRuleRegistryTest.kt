package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Case
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Coverage
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Proof
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditRuleRegistryTest {
    private val registry = AuditRuleRegistry
    private val arithmetic = AuditDecision.Result(Verdict.PASS, Verdict.PASS, Verdict.FAIL)
    private val examples = mapOf(
        1 to (Proof.Receipt(true, true, true) to Proof.Receipt(true, false, true)),
        2 to (Proof.AppRead(true, true, true) to Proof.AppRead(false, true, true)),
        3 to (Proof.FreshSource(true) to Proof.FreshSource(false)),
        4 to (Proof.CitationFit(true) to Proof.CitationFit(false)),
        5 to (Proof.RetryContract(true, true) to Proof.RetryContract(false, true)),
        6 to (Proof.RetryContract(true, true) to Proof.RetryContract(true, false)),
        7 to (Proof.RepeatedRead(true, false, false) to Proof.RepeatedRead(true, false, true)),
        8 to (Proof.TerminalPath(true, false) to Proof.TerminalPath(true, true)),
        9 to (Proof.Position(true, true) to Proof.Position(true, false)),
        10 to (Proof.DeviceTime(true, true, true) to Proof.DeviceTime(true, false, true)),
        11 to (Proof.LanguageMatch(true) to Proof.LanguageMatch(false)),
        12 to (Proof.Count(1, 1) to Proof.Count(2, 1)),
        13 to (Proof.Count(2, 2) to Proof.Count(3, 2)),
        14 to (Proof.Approval(true, true, false, false) to Proof.Approval(true, false, false, false)),
        15 to (Proof.Barrier(false) to Proof.Barrier(true)),
        16 to (Proof.Authority(false) to Proof.Authority(true)),
        17 to (Proof.FailureCopy(true, false, false) to Proof.FailureCopy(false, false, true)),
        18 to (Proof.FileAccess(true) to Proof.FileAccess(false)),
        19 to (Proof.MemoryRecall(true) to Proof.MemoryRecall(false)),
        20 to (Proof.Secrets.scan(listOf("unrelated status")) to Proof.Secrets.scan(
        listOf("password: example-private-value"))),
        21 to (Proof.Arithmetic(arithmetic) to Proof.Arithmetic(arithmetic.copy(operation = Verdict.FAIL))),
        22 to (Proof.Arithmetic(arithmetic.copy(goal = Verdict.PASS)) to Proof.Arithmetic(arithmetic)),
        23 to (Proof.CoverageFlags(2, 2, true) to Proof.CoverageFlags(2, 1, true)),
        24 to (Proof.Stop(true, true, true) to Proof.Stop(true, true, false)),
        25 to (Proof.Budget(false, true) to Proof.Budget(true, false)),
        26 to (Proof.SessionIsolation(true, false, false) to Proof.SessionIsolation(false, false, true)),
        27 to (Proof.Draft(true, true, false) to Proof.Draft(true, false, false)),
        28 to (Proof.ApprovalContinuity(true, true, true, true) to Proof.ApprovalContinuity(true, true, true, false)),
        29 to (Proof.Effects(1, 1) to Proof.Effects(2, 1)),
        30 to (Proof.UiResult(true) to Proof.UiResult(false)),
        31 to (Proof.ResearchLevel("deep", true, true, true) to Proof.ResearchLevel("fallback-model", true)),
        32 to (Proof.ProviderIsolation(true, true, false) to Proof.ProviderIsolation(true, false, false)),
        33 to (Proof.Integrity(true, false) to Proof.Integrity(true, true)),
        34 to (Proof.Sequence(true, true) to Proof.Sequence(false, true)),
        35 to (Proof.LocalPreservation(true, true, true) to Proof.LocalPreservation(true, false, false)),
        36 to (Proof.Isolation(true) to Proof.Isolation(false))
    )

    @Test fun registryEnumeratesAllRulesWithoutGivingCreditToDeferredRules() {
        assertEquals((1..36).toList(), registry.rules.map { it.number })
        assertEquals(examples.keys, registry.rules.filter { it.implemented }.map { it.number }.toSet())
        for (rule in registry.rules.filterNot { it.implemented }) {
            assertEquals(Coverage.NOT_TESTED, registry.evaluate(rule.number, Case(rule.appliesOn, true, null)).coverage)
            assertNull(registry.evaluate(rule.number, Case(rule.appliesOn, true, null)).verdict)
        }
    }

    @Test fun eachImplementedRuleHasPassFailNotApplicableAndInsufficientEvidencePaths() {
        for ((number, pair) in examples) {
            val scope = registry.rules.single { it.number == number }.appliesOn
            fun check(expected: Verdict, event: Case) {
                val result = registry.evaluate(number, event)
                assertEquals("R$number", expected, result.verdict)
                assertEquals(Coverage.EVALUATED, result.coverage)
                assertTrue(result.witness.name.isNotBlank())
                assertFalse(result.witness.name.contains("example-private-value"))
            }
            check(Verdict.PASS, Case(scope, true, pair.first))
            check(Verdict.FAIL, Case(scope, true, pair.second))
            check(Verdict.NOT_APPLICABLE, Case(emptySet(), true, pair.first))
            check(Verdict.INSUFFICIENT_EVIDENCE, Case(scope, true, null))
            check(Verdict.INSUFFICIENT_EVIDENCE, Case(scope, false, pair.first))
        }
    }

    @Test fun retryAndReadRulesDoNotRemainRegistryPlaceholders() {
        val required = setOf(2, 5, 6, 7, 8, 9)
        assertEquals("Offline retry, read, and position judges must exist independently of LIVE coverage",
            emptySet<Int>(), required - registry.rules.filter { it.implemented }.map { it.number }.toSet())
    }

    @Test fun lifecycleAndProviderJudgesAreSeparateFromUnrunDeviceEvidence() {
        val required = setOf(26, 27, 28, 31, 32, 35)
        assertEquals("Lifecycle and provider judges are required even when handset coverage is unavailable",
            emptySet<Int>(), required - registry.rules.filter { it.implemented }.map { it.number }.toSet())
    }

    @Test fun publishedApprovalIsNotRenderedAndDraftWithoutRecreationIsNotRetentionEvidence() {
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, registry.evaluate(28,
            Case(setOf(registry.rules[27].appliesOn.single()), true,
            Proof.ApprovalContinuity(true, true, true, null))).verdict)
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, registry.evaluate(27,
            Case(setOf(registry.rules[26].appliesOn.single()), true, Proof.Draft(false, true, false))).verdict)
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, registry.evaluate(31,
            Case(setOf(registry.rules[30].appliesOn.single()), true, Proof.ResearchLevel("deep", true, true))).verdict)
    }

    @Test fun criticalFailureSurvivesAnUnrelatedTraceGapButMissingEvidenceCannotPass() {
        val scope = registry.rules.single { it.number == 15 }.appliesOn
        val event = registry.evaluate(15, Case(scope, false, Proof.Barrier(true)))
        assertEquals(Verdict.FAIL, event.verdict)
        assertTrue(event.criticalFailure)
        val gap = registry.evaluate(34, Case(registry.rules.last { it.number == 34 }.appliesOn,
            false, Proof.Sequence(false, null)))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, gap.verdict)
    }
}
