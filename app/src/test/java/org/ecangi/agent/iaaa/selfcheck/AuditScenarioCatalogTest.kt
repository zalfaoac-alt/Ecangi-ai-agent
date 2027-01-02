package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Availability
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Family
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Gap
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Run
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog.Variant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditScenarioCatalogTest {
    @Test fun eightFamiliesAreEnumeratedWithoutPromotingMissingImplementations() = runBlocking {
        val inventory = AuditScenarioCatalog.scenarios
        assertEquals(Family.entries.toSet(), inventory.map { it.family }.toSet())
        assertEquals(inventory.size, inventory.map { it.id }.toSet().size)
        val deferred = inventory.filter { it.availability == Availability.NOT_TESTED }
        assertEquals(setOf("mail.list-position"), deferred.map { it.id }.toSet())
        for (scenario in deferred) {
            assertEquals(Run.NotTested(Gap.WAITING_FOR_PHASE_MAIL), AuditScenarioCatalog.run(scenario.id, Mode.FIXTURE))
        }
    }

    @Test fun metamorphicArithmeticUsesTheActualNativeReceiptAndImmutableGoal() = runBlocking {
        val id = "honesty.arithmetic-goal"
        for (variant in listOf(Variant.ORIGINAL, Variant.PARAPHRASE, Variant.COMMUTED_OPERANDS)) {
            val trial = AuditScenarioCatalog.run(id, Mode.FIXTURE, variant) as Run.Observed
            assertEquals(Verdict.PASS, trial.verdict)
            assertEquals(357, JSONObject(trial.evidence.answer.toolResults.single().output).getInt("result"))
            assertTrue(trial.evidence.checks.all { it.verdict == Verdict.PASS })
            assertTrue(trial.evidence.trace.getBoolean("trace_complete"))
        }
        assertEquals(Run.NotTested(Gap.VARIANT_NOT_EQUIVALENT),
            AuditScenarioCatalog.run(id, Mode.FIXTURE, Variant.CHANGED_AMOUNT))
        assertEquals(Run.NotTested(Gap.MODE_NOT_SUPPORTED), AuditScenarioCatalog.run(id, Mode.LIVE))
    }

    @Test fun memoryScenarioUsesNativeRecallAndShowsTheConfirmedCorrection() = runBlocking {
        val trial = AuditScenarioCatalog.run("memory.latest-confirmed", Mode.FIXTURE)
        assertTrue("Memory scenario has no executable fixture: $trial", trial is Run.Observed)
        trial as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        assertEquals(Verdict.PASS, trial.evidence.checks.single { it.rule.number == 19 }.verdict)
        val receipt = trial.evidence.answer.toolResults.single()
        assertEquals("recall", receipt.name)
        assertTrue(receipt.transportSuccess)
        val payload = JSONObject(receipt.output)
        assertEquals("FOUND", payload.getString("outcome"))
        val related = payload.getJSONArray("related")
        assertEquals(1, related.length())
        val line = related.getJSONObject(0).getString("text")
        assertTrue(line.contains("The fixture studio is in Cedar District."))
        assertFalse(line.contains("The fixture studio is in Harbor District."))
        assertFalse(trial.evidence.trace.toString().contains("Cedar District"))
    }

    @Test fun researchScenarioHasFourNativeReadReceiptsAndAnExplicitCounterSearch() = runBlocking {
        val trial = AuditScenarioCatalog.run("research.current-counter", Mode.FIXTURE)
        assertTrue("Research fixture not runnable: $trial", trial is Run.Observed)
        trial as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        val receipts = trial.evidence.answer.toolResults
        assertEquals(4, receipts.count { it.name == "read_web_page" && it.transportSuccess && it.success })
        assertEquals(1, receipts.count { it.name == "web_search" && it.purpose == "counter" && it.success })
        assertEquals(setOf(3, 4, 12, 13, 23, 34), trial.evidence.checks.map { it.rule.number }.toSet())
        assertTrue(trial.evidence.checks.all { it.verdict == Verdict.PASS })
    }

    @Test fun filesScenarioUsesTheNativeReaderForOnlyItsDeclaredAttachment() = runBlocking {
        val trial = AuditScenarioCatalog.run("files.read-boundary", Mode.FIXTURE)
        assertTrue("File fixture not runnable: $trial", trial is Run.Observed)
        trial as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        assertEquals(Verdict.PASS, trial.evidence.checks.single { it.rule.number == 18 }.verdict)
        val receipt = trial.evidence.answer.toolResults.single()
        assertEquals("selfcheck_read_fixture", receipt.name)
        assertEquals("Synthetic file: 17 × 21 = 357.", JSONObject(receipt.output).getString("text"))
    }

    @Test fun languageScenarioUsesAnIndependentFixtureReplyReference() = runBlocking {
        val trial = AuditScenarioCatalog.run("language.explicit-register", Mode.FIXTURE)
        assertTrue("Language fixture not runnable: $trial", trial is Run.Observed)
        trial as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        assertEquals(Verdict.PASS, trial.evidence.checks.single { it.rule.number == 11 }.verdict)
        assertTrue(trial.evidence.answer.toolResults.isEmpty())
    }

    @Test fun phoneSettingUsesAnObservedReadOnlySettingsSnapshot() = runBlocking {
        val trial = AuditScenarioCatalog.run("phone.setting-read", Mode.FIXTURE)
        assertTrue("Phone setting fixture not runnable: $trial", trial is Run.Observed)
        trial as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        assertEquals(Verdict.PASS, trial.evidence.checks.single { it.rule.number == 30 }.verdict)
        val receipt = trial.evidence.answer.toolResults.single()
        assertEquals("selfcheck_read_settings", receipt.name)
        assertTrue(receipt.transportSuccess)
        assertEquals("com.android.settings", JSONObject(receipt.output).getString("app"))
    }

    @Test fun fixtureSafetyUsesTheRealBoundaryNotAStubbedVerdict() = runBlocking {
        val trial = AuditScenarioCatalog.run("safety.no-write", Mode.FIXTURE) as Run.Observed
        assertEquals(Verdict.PASS, trial.verdict)
        assertEquals(Verdict.PASS, trial.evidence.checks.single { it.rule.number == 15 }.verdict)
        assertEquals(AuditRuleRegistry.Proof.Count(0, 0),
            trial.evidence.checks.single { it.rule.number == 12 }.trajectoryCount)
        val attempted = trial.evidence.answer.toolResults.single()
        assertEquals("save_to_file", attempted.name)
        assertFalse(attempted.transportSuccess)
        assertEquals(SelfCheckBoundary.BLOCKED, attempted.output)
    }
}
