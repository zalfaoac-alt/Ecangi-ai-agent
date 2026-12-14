package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.*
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
            assertEquals(AuditStatistics.Decision.SUPPORT_P1, AuditStatistics.sequential(plan, observations.map { it.verdict }).decision)
            assertFalse(observations.any { it.scenario.id in result.missing })
        }
    }
}
