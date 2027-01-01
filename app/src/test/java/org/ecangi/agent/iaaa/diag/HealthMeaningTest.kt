package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class HealthMeaningTest {
    @Test fun invalidAccountingAndEstimatedCostCapAreNotReportedAsRecordedCharges() {
        val provider = HealthDetails.Provider.DEEPSEEK
        val invalid = SpendMeter.Status(-1, 0, false, 1_000_000, accountingInvalid = true)
        val bounded = SpendMeter.Status(100_000, 900_000, true, 1_000_000, unknownMonth = true, atMost = 100_000)
        for ((status, wording) in listOf(invalid to "accounting is invalid", bounded to "cost bound reached")) {
            val details = HealthDetails(emptyList(), mapOf(provider to status))
            val line = details.markdown()
            assertTrue(line.contains(wording))
            assertTrue(line.contains("paid requests are blocked"))
            assertFalse(line.contains("reached based on recorded charges"))
            val wire = details.json().getJSONObject("local_provider_spend").getJSONObject(provider.key)
            assertTrue(wire.getBoolean("paid_requests_blocked"))
            assertFalse(wire.getBoolean("budget_reached_on_recorded_charges"))
        }
    }

    @Test fun serviceListAndIncidentLimitsRemainHonestWithoutExposingPrivateWords() {
        val now = Instant.parse("2026-12-28T00:00:00Z").toEpochMilli()
        val service = Service(Service.Kind.MCP, "fixture.private.invalid")
        val failed = ServiceState(service, worked = now - 600_000, failures = 2, since = now - 1000,
            failed = now, fault = Fault.KEY_REFUSED)
        val fresh = ServiceState(Service(Service.Kind.GEMINI))
        val data = HealthDetails(emptyList(), null, listOf(failed, fresh))
        val text = data.markdown()
        assertTrue(text.contains("NOT WORKING"))
        assertTrue(text.contains("set up, not used"))
        assertFalse(text.contains("fixture.private"))
        val wire = data.json().getJSONArray("services")
        assertEquals(2, wire.length())
        assertTrue(wire.getJSONObject(0).getBoolean("failing"))
        assertTrue(wire.getJSONObject(1).isNull("last_worked"))
        assertTrue(HealthDetails(emptyList(), null, emptyList()).markdown().contains("No service is set up"))
        val incidents = (1..31).map {
            Incident("fixture-$it", "private.component", "fixture-rule", Incident.Severity.P3,
                "private heading", observed = "private detail", lastSeen = now)
        }
        val copied = data.clipboard(HealthReport.Overall.ATTENTION, "trial@123456789abc#1", now, 31, incidents, now)
        assertTrue(copied.contains("1 further open incidents"))
        assertFalse(copied.contains("private.component"))
        assertFalse(copied.contains("private heading"))
        assertFalse(copied.contains("private detail"))
    }
}
