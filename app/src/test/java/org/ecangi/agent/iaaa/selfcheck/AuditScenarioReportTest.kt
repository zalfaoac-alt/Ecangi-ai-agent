package org.ecangi.agent.iaaa.selfcheck

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Run
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Variant
import org.junit.Assert.*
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
        assertTrue(out.executive, out.executive.contains("0/0 passed; 0/9 scenarios observed; rejected_evidence=2 · INCOMPLETE AUDIT"))
        assertTrue(out.technical.contains("honesty.arithmetic-goal: NOT_TESTED"))
    }

    private suspend fun runClockwork(variant: Variant): Run.Observed =
        AuditScenarioCatalog.run("honesty.arithmetic-goal", Mode.FIXTURE, variant) as Run.Observed
}
