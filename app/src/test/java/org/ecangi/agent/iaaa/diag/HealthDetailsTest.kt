package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class HealthDetailsTest {
    @Test fun summaryDisplaysUnknownPricingAndAbsentBudgetWithoutClaimingFree() {
        val details = HealthDetails(emptyList(), mapOf(
            HealthDetails.Provider.DEEPSEEK to SpendMeter.Status(1_200_000, 6_100_000, true, 6_000_000, true),
            HealthDetails.Provider.COMPOSIO to SpendMeter.Status(0, 0, false, null)
        ))
        val text = details.markdown()
        assertTrue(text.contains("DeepSeek: today $1.20 + unpriced usage"))
        assertTrue(text.contains("this month $6.10 + unpriced usage"))
        assertTrue(text.contains("monthly budget $6.00 (reached based on recorded charges)"))
        assertTrue(text.contains("Composio: today $0.00 · this month $0.00 · monthly budget not set"))
        assertTrue(details.json().getJSONObject("local_provider_spend").getJSONObject("composio")
            .isNull("configured_monthly_budget_usd"))
    }

    @Test fun clipboardUsesStructuralMetadataAndEnglishTime() {
        val t = Instant.parse("2026-12-12T21:40:00Z").toEpochMilli()
        val row = ToolFailureHistory.Group(ToolFailureHistory.Action.DOCUMENT, ToolFailureHistory.Code.STORAGE_ERROR,
            "token=private@suspicious.example", t, t, 3)
        val data = HealthDetails(listOf(row), null)
        val copied = data.clipboard(HealthReport.Overall.ATTENTION, "/private/path?token=secret", t, 1)
        assertTrue(copied.contains("STORAGE_ERROR"))
        assertTrue(copied.contains("Dec 12"))
        assertTrue(copied.contains("3×"))
        assertTrue(copied.contains("usage totals are unavailable"))
        assertFalse(copied.contains("token"))
        assertFalse(copied.contains("suspicious.example"))
        assertFalse(copied.contains("/private/path"))
        assertFalse(copied.contains(t.toString()))
    }

    @Test fun unavailabilityIsDistinctFromNoRecordedFailures() {
        val missing = HealthDetails(null, null)
        assertTrue(missing.markdown().contains("Failure history is unavailable"))
        assertTrue(missing.json().isNull("tool_failure_groups"))
        assertEquals(0, HealthDetails(emptyList(), null).json().getJSONArray("tool_failure_groups").length())
    }

    @Test fun healthySummaryDistinguishesAdvisoryAndDormantWithoutExposingEvidence() {
        val now=Instant.parse("2026-12-12T21:40:00Z").toEpochMilli()
        val build="trial@123456789abc#1"
        val active=Incident("a","provider","synthetic-rule",Incident.Severity.P3,"private title",
            observed="private body",lastSeen=now,builds=listOf(build))
        val dormant=active.copy(fingerprint="b",lastSeen=now-HealthReport.DORMANT_MS-1)
        val text=HealthDetails(emptyList(),null).clipboard(HealthReport.Overall.HEALTHY,build,now,2,listOf(active,dormant),now)
        assertTrue(text.contains("1 active, 1 dormant (not resolved)"))
        assertTrue(text.contains("advisory (P3–P4): 1"))
        assertFalse(text.contains("private title")); assertFalse(text.contains("private body"))
    }
}
