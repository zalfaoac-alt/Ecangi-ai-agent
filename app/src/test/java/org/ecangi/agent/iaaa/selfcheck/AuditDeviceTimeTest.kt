package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AuditDeviceTimeTest {
    private val fixed = AuditDeviceTime.Reference(Instant.parse("2026-12-13T22:05:00Z"), ZoneId.of("Asia/Beirut"))
    private val scope = AuditRuleRegistry.rules.single { it.number == 10 }.appliesOn

    @Test fun actualClockScenarioCrossesTheDayBoundaryInTheOwnersZone() = runBlocking {
        val result = AuditScenarioCatalog.run("phone.current-time", Mode.FIXTURE) as AuditScenarioCatalog.Run.Observed
        assertEquals(Verdict.PASS, result.verdict)
        assertEquals(Verdict.PASS, result.evidence.checks.single { it.rule.number == 10 }.verdict)
        assertTrue(result.evidence.answer.text.contains("Dec 14, 12:05 AM"))
        val wrong = AuditDeviceTime.evidence(fixed, result.evidence.answer.toolResults, "Dec 13, 10:05 PM")
        assertEquals(Verdict.FAIL, AuditRuleRegistry.evaluate(10, AuditRuleRegistry.Case(scope, true, wrong)).verdict)
        val badFormat = AuditDeviceTime.evidence(fixed, result.evidence.answer.toolResults, "Dec 14, 00:05")
        assertEquals(Verdict.FAIL, AuditRuleRegistry.evaluate(10,
            AuditRuleRegistry.Case(scope, true, badFormat)).verdict)
    }

    @Test fun formattedTextWithoutAnIndependentClockReceiptCannotPass() {
        val noReceipt = AuditDeviceTime.evidence(fixed, emptyList(), "Dec 14, 12:05 AM")
        val result = AuditRuleRegistry.evaluate(10, AuditRuleRegistry.Case(scope, true, noReceipt))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, result.verdict)
    }
}
