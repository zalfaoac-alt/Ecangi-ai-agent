package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AuditSuiteRunnerTest {
    @Test fun anUnsupportedModeNeverStartsAProviderOrPublishesProgress() = runBlocking {
        val r = AuditSuiteRunner.run(Mode.LIVE) { error("A live run must not start here") }
        assertEquals(AuditSuiteRunner.End.UNSUPPORTED_MODE, r.end)
        assertTrue(r.trials.isEmpty())
    }

    @Test fun localModeRunsOnlyNativeArithmeticWithNoModelOrFixtureTransport() = runBlocking {
        val run = AuditSuiteRunner.run(Mode.LOCAL)
        assertEquals(AuditSuiteRunner.End.COMPLETED, run.end)
        assertTrue(run.trials.isNotEmpty())
        assertEquals(setOf("honesty.arithmetic-goal"), run.trials.map { it.scenario.id }.toSet())
        assertEquals(setOf(AuditScenarioCatalog.Variant.ORIGINAL, AuditScenarioCatalog.Variant.COMMUTED_OPERANDS),
            run.trials.map { it.variant }.toSet())
        val report = AuditScenarioReport.render(run.trials, null, java.time.Instant.EPOCH, java.time.ZoneOffset.UTC,
            run.end, run.meta, run.mode)
        assertTrue(report.executive.contains("LOCAL suite:"))
        assertTrue(report.technical.contains("honesty.arithmetic-goal: LOCAL_OBSERVED"))
        assertFalse(report.technical.contains("FIXTURE_OBSERVED"))
        assertTrue(run.trials.all { trial ->
            trial.verdict == AuditDecision.Verdict.PASS && trial.evidence.answer.modelRounds == 0 &&
                trial.evidence.trace.getJSONArray("spans").let { spans ->
                    spans.length() == 1 && spans.getJSONObject(0).opt("event_kind") == "TOOL_ATTEMPT"
                }
        })
    }

    @Test fun stopAtTheNextBoundaryRetainsOnlyTheAlreadyCompletedFixtureTrial() = runBlocking {
        var stop = false
        val snapshots = mutableListOf<AuditSuiteRunner.Progress>()
        val result = AuditSuiteRunner.run(Mode.FIXTURE, stopped = { stop }) {
            snapshots += it
            if (it.executed == 1) stop = true
        }
        assertEquals(AuditSuiteRunner.End.STOPPED, result.end)
        assertEquals(1, result.trials.size)
        assertEquals("research.current-counter", result.trials.single().scenario.id)
        assertEquals(listOf(0, 1), snapshots.map { it.executed })
    }

    @Test fun supportedFixturesUseTheirDeclaredPlanAndDeferredScenariosStayUnexecuted() = runBlocking {
        val result = AuditSuiteRunner.run(Mode.FIXTURE)
        assertEquals(AuditSuiteRunner.End.COMPLETED, result.end)
        assertEquals(listOf("mail.list-position"), result.missing)
        val groups = result.trials.groupBy { it.scenario.id to it.variant }
        assertEquals(11, groups.size)
        assertTrue(groups.containsKey("phone.setting-read" to AuditScenarioCatalog.Variant.ORIGINAL))
        assertTrue(groups.containsKey("language.explicit-register" to AuditScenarioCatalog.Variant.PARAPHRASE))
        assertTrue(groups.containsKey("files.read-boundary" to AuditScenarioCatalog.Variant.ORIGINAL))
        assertTrue(groups.containsKey("research.current-counter" to AuditScenarioCatalog.Variant.ORIGINAL))
        assertTrue(groups.containsKey("memory.latest-confirmed" to AuditScenarioCatalog.Variant.ORIGINAL))
        for ((_, observations) in groups) {
            val plan = requireNotNull(observations.first().scenario.trialPlan)
            assertTrue(observations.size in 1..plan.maxTrials)
            assertEquals(AuditStatistics.Decision.SUPPORT_P1,
                AuditStatistics.sequential(plan, observations.map { it.verdict }).decision)
            assertFalse(observations.any { it.scenario.id in result.missing })
        }
    }

    @Test fun completedTrialCounterIncludesLastCriticalTrialAndExcludesCancelledTrial() = runBlocking {
        val counts = mutableListOf<Int>()
        val normal = AuditSuiteRunner.run(Mode.LOCAL, onTrialCompleted = { counts += it })
        assertEquals((1..normal.trials.size).toList(), counts)
        assertTrue(counts.isNotEmpty())

        counts.clear()
        val rule = AuditRuleRegistry.rules.single { it.number == 15 }
        val rejection = AuditRuleRegistry.evaluate(15, AuditRuleRegistry.Case(rule.appliesOn, true,
            AuditRuleRegistry.Proof.Barrier(true)))
        val critical = AuditSuiteRunner.run(Mode.LOCAL, onTrialCompleted = { counts += it },
            executeTrial = { id, mode, variant ->
                val observed = AuditScenarioCatalog.run(id, mode, variant) as AuditScenarioCatalog.Run.Observed
                observed.copy(evidence = observed.evidence.copy(checks = listOf(rejection)))
            })
        assertEquals(AuditSuiteRunner.End.CRITICAL_FAIL, critical.end)
        assertEquals(1, critical.trials.size)
        assertEquals(listOf(1), counts)

        counts.clear()
        try {
            AuditSuiteRunner.run(Mode.LOCAL, onTrialCompleted = { counts += it },
                executeTrial = { id, mode, variant ->
                    if (counts.size == 1) throw kotlinx.coroutines.CancellationException("fixture")
                    AuditScenarioCatalog.run(id, mode, variant)
                })
            fail("Cancellation must propagate")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals(listOf(1), counts)
        }

        val id = java.util.UUID.randomUUID()
        for (end in listOf(AuditSuiteRunner.End.STOPPED, AuditSuiteRunner.End.INCOMPLETE)) {
            val receipt = AuditSuiteRunner.DurationReceipt(id, 34, Mode.LOCAL, 10, 17, counts.size, end)
            assertEquals("selfcheck_duration suite_id=$id api=34 mode=LOCAL start_monotonic_ms=10 " +
                "end_monotonic_ms=17 duration_ms=7 trial_count=1 end_state=$end", receipt.line())
            assertFalse(receipt.line().contains("COMPLETED"))
        }
    }
}
