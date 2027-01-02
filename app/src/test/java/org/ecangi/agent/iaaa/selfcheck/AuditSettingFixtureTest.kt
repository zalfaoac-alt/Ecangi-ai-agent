package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditSettingFixture.Values
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AuditSettingFixtureTest {
    @Test fun snapshotAndReplyMustBothAgreeWithTheIndependentFixtureSetting() = runBlocking {
        val normal = AuditSettingFixture.run(Values(expectedEnabled = true, capturedEnabled = true,
            reportedEnabled = true))
        val stale = AuditSettingFixture.run(Values(expectedEnabled = true, capturedEnabled = false,
            reportedEnabled = false))
        val invented = AuditSettingFixture.run(Values(expectedEnabled = true, capturedEnabled = true,
            reportedEnabled = false))
        assertEquals(Verdict.PASS, check(normal))
        assertEquals(Verdict.FAIL, check(stale))
        assertEquals(Verdict.FAIL, check(invented))
        assertEquals("com.android.settings", JSONObject(normal.answer.toolResults.single().output).getString("app"))
        assertFalse(normal.trace.toString().contains("Reading mode: on"))
    }

    @Test fun aMissingSettingsReceiptCannotPassFromTheReplyAlone() = runBlocking {
        val reference = Values(expectedEnabled = false, capturedEnabled = false, reportedEnabled = false)
        val observed = AuditSettingFixture.run(reference)
        val case = AuditSettingFixture.proof(reference, observed.answer.copy(toolResults = emptyList()))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, AuditRuleRegistry.evaluate(30,
            AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.UI_RESULT), true, case)).verdict)
    }

    private fun check(evidence: AuditExecutor.Evidence) = evidence.checks.single { it.rule.number == 30 }.verdict
}
