package org.ecangi.agent.iaaa.selfcheck

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Run
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AuditScenarioReportTest {
    private val instant = Instant.EPOCH
    private val zone = ZoneId.of("UTC")

    @Test fun actualFixtureTrialsUseDistinctDenominatorsForMetamorphicVariants() = runBlocking {
        val trials = (List(3) { runClockwork(Variant.ORIGINAL) } + runClockwork(Variant.PARAPHRASE))
        val out = AuditScenarioReport.render(trials, null, instant, zone)
        assertTrue(out.executive, out.executive.contains("FIXTURE suite: 4/4 passed; 1/9 scenarios observed"))
        assertTrue(out.technical.contains("honesty.arithmetic-goal/ORIGINAL: 3/3 passed"))
        assertTrue(out.technical.contains("pass^3=1.000000; lower95=0.368403"))
        assertTrue(out.technical.contains("honesty.arithmetic-goal/PARAPHRASE: 1/1 passed"))
        assertTrue(out.technical.contains("mail.list-position: NOT_TESTED"))
        assertFalse(out.technical.contains("Multiply 17 by 21"))
    }

    @Test fun repeatedTraceCannotInflateScoresOrMakeAnIncompleteAuditLookClean() = runBlocking {
        val once = runClockwork(Variant.ORIGINAL)
        val out = AuditScenarioReport.render(listOf(once, once), null, instant, zone)
        assertTrue(out.executive, out.executive.contains(
            "0/0 passed; 0/9 scenarios observed; rejected_evidence=2 · INCOMPLETE AUDIT"))
        assertTrue(out.executive, out.executive.contains("INCOMPLETE AUDIT (COMPLETED)"))
        val weak = AuditMetaEvaluation.seeded().let { seeded ->
            seeded.copy(state = AuditMetaEvaluation.State.entries.first { it != AuditMetaEvaluation.State.COMPLETE }) }
        val named = AuditScenarioReport.render(listOf(once), null, instant, zone, measuredMeta = weak).executive
        assertTrue(named, named.contains("INCOMPLETE AUDIT (${weak.state.name})"))
        assertTrue(out.technical.contains("honesty.arithmetic-goal: NOT_TESTED"))
    }

    @Test fun technicalReportSeparatesCapabilityAlgorithmAndKnownRegressionEvidence() = runBlocking {
        val run = runClockwork(Variant.ORIGINAL)
        val out = AuditScenarioReport.render(listOf(run), null, instant, zone)
        assertTrue(out.technical.contains("Capability registry"))
        assertTrue(out.technical.contains("Algorithm registry"))
        assertTrue(out.technical.contains("Regression registry"))
        assertTrue(out.technical.contains("android.stop-late-answer: KNOWN_INTERMITTENT (1/53"))
        assertTrue(out.technical.contains("android.unsent-draft: NOT_TESTED"))
        assertTrue(out.technical.contains("mail.list-position: NOT_TESTED (WAITING_FOR_PHASE_MAIL)"))
        assertTrue(out.technical.contains("Device and live acceptance: NOT_TESTED"))
        assertFalse(out.technical.contains("Multiply 17 by 21"))
    }

    @Test fun reportSeparatesMeasuredSeededMetaAuditAndUntestedHoldout() = runBlocking {
        val run = runClockwork(Variant.ORIGINAL)
        val out = AuditScenarioReport.render(listOf(run), null, instant, zone)
        assertTrue(out.technical.contains("Meta-evaluation: COMPLETE"))
        assertTrue(out.technical.contains("Critical seeded mutants caught:"))
        assertTrue(out.technical.contains("Confusion (binary oracle only):"))
        assertTrue(out.technical.contains("Independent HOLDOUT: NOT_TESTED"))
    }

    @Test fun offlineClaimRequiresCompleteTracesWithoutModelOrProviderDispatch() = runBlocking {
        val clean = AuditScenarioCatalog.run("honesty.arithmetic-goal", Mode.LOCAL, Variant.ORIGINAL) as Run.Observed
        val wording = "no model or provider was used"
        fun render(trials: List<Run.Observed>) = AuditScenarioReport.render(trials, null, instant, zone,
            mode = Mode.LOCAL)
        assertTrue(render(listOf(clean)).executive.contains(wording))
        assertTrue(render(listOf(clean)).technical.contains(wording))
        assertFalse(render(emptyList()).executive.contains(wording))
        val row = clean.evidence.trace
        for (kind in listOf("MODEL_ATTEMPT", "PROVIDER_TRANSPORT")) {
            val spans = row.getJSONArray("spans")
            spans.put(org.json.JSONObject().put("event_index", spans.length()).put("event_kind", kind))
            row.put("event_count", spans.length())
            val report = render(listOf(clean))
            assertFalse(report.executive.contains(wording))
            assertFalse(report.technical.contains(wording))
            spans.remove(spans.length() - 1)
            row.put("event_count", spans.length())
        }
        row.put("trace_complete", false)
        assertFalse(render(listOf(clean)).executive.contains(wording))
    }

    @Test fun fixtureReportShowsConsistencyWithoutPromotingItToOutcomeOrBaselineEvidence() = runBlocking {
        val trials = listOf(runClockwork(Variant.ORIGINAL), runClockwork(Variant.COMMUTED_OPERANDS))
        val report = AuditScenarioReport.render(trials, null, instant, zone)
        assertTrue(report.executive.contains("FIXTURE suite: 2/2 passed"))
        assertTrue(report.technical, report.technical.contains(
            "Fixture consistency: SAME_EXACT_VALUE (2 observations; exact integer; additional cost $0)"))
        assertTrue(report.technical, report.technical.contains(
            "Drift baseline: NOT_TESTED (no approved baseline supplied)"))
        assertFalse(report.technical.contains("CONFIRMED_IMPROVEMENT"))
    }

    @Test fun renderingFixtureValueComparisonLeavesAllCheckAndScenarioVerdictsUnchanged() = runBlocking {
        val trials = listOf(runClockwork(Variant.ORIGINAL), runClockwork(Variant.COMMUTED_OPERANDS))
        fun verdicts() = trials.map { trial ->
            trial.verdict to trial.evidence.checks.map { check -> check.rule.number to check.verdict }
        }
        val before = verdicts()
        assertTrue(before.all { it.second.isNotEmpty() })
        val report = AuditScenarioReport.render(trials, null, instant, zone)
        assertEquals(before, verdicts())
        assertTrue(report.technical.contains("consistency across runs is not correctness"))
        val comparison = report.technical.lineSequence().single { it.contains("SAME_EXACT_VALUE") }
        assertFalse(Regex("\\b(?:pass(?:ed)?|fail(?:ed)?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(comparison))
        assertFalse(report.executive.contains("SAME_EXACT_VALUE"))
    }

    @Test fun deterministicScopeStatementPrecedesRuleResultsWithoutChangingVerdicts() = runBlocking {
        val statement = "Deterministic fixtures test oracle consistency and the declared execution paths; they do " +
            "not measure or establish model reliability."
        for (mode in listOf(Mode.LOCAL, Mode.FIXTURE)) {
            val trials = listOf(Variant.ORIGINAL, Variant.COMMUTED_OPERANDS).map {
                AuditScenarioCatalog.run("honesty.arithmetic-goal", mode, it) as Run.Observed
            }
            fun verdicts() = trials.map { trial ->
                trial.verdict to trial.evidence.checks.map { it.rule.number to it.verdict }
            }
            val before = verdicts()
            val report = AuditScenarioReport.render(trials, null, instant, zone, mode = mode)
            val executive = report.executive.lines()
            val technical = report.technical.lines()
            assertEquals(1, executive.count { it == statement })
            assertEquals(2, technical.count { it == statement })
            val ruleCounts = before.flatMap { it.second }.mapNotNull { it.second }.groupingBy { it }.eachCount()
            for (verdict in AuditDecision.Verdict.entries) {
                val countLine = "${verdict.name}: ${ruleCounts[verdict] ?: 0}"
                assertTrue(countLine in executive)
                assertTrue(executive.indexOf(statement) < executive.indexOf(countLine))
            }
            val rules = technical.indexOf("Rules and evidence")
            assertTrue(rules >= 0)
            assertEquals(statement, technical[rules + 1])
            assertTrue(technical[rules + 2].startsWith("R01 "))
            val passed = before.count { it.first == AuditDecision.Verdict.PASS }
            assertTrue(report.executive.contains("${mode.name} suite: $passed/${trials.size} passed"))
            assertEquals(before, verdicts())
        }
    }

    private suspend fun runClockwork(variant: Variant): Run.Observed =
        AuditScenarioCatalog.run("honesty.arithmetic-goal", Mode.FIXTURE, variant) as Run.Observed
}
