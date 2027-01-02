package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderQuotaMonitorTest {
    private class Records : DynamicProviderRegistry.Records {
        private var data = ""
        override fun read() = data
        override fun write(value: String) { data = value }
    }
    private fun qualified(registry: DynamicProviderRegistry, free: Boolean): DynamicProviderRegistry.Profile {
        val m = if (free) BackupModel.of("New router label", "https://openrouter.ai/api/v1", "v/m:free", "0", "0")
            else BackupModel.of("Other provider", "https://new.example/v1", "m", "1", "2")
        return registry.qualify(registry.add(m!!, "dummy-token", !free), ModelExam.Result.PASSED, true)!!
    }

    @Test fun quotaMonitorReadsOnlyEligibleFreeProfilesAndDoesNotSendWhenOff() = runBlocking {
        val r = DynamicProviderRegistry(Records())
        val free = qualified(r, true)
        qualified(r, false)
        val contacted = mutableListOf<String>()
        DynamicProviderQuotaMonitor.refresh(r, { false }, { false }, 100) { p, _ ->
            contacted += p.id
            FreeQuotaEvidence.Counter(50, 20)
        }
        assertTrue(contacted.isEmpty())
        DynamicProviderQuotaMonitor.refresh(r, { true }, { false }, 200) { p, guard ->
            guard(); contacted += p.id
            FreeQuotaEvidence.Counter(50, 20)
        }
        assertEquals(listOf(free.id), contacted)
        assertEquals(20, r.get(free.id)!!.health.quotaRemaining)
        assertEquals(50, r.get(free.id)!!.health.quotaLimit)
        assertEquals(200L, r.get(free.id)!!.health.quotaCheckedAtMillis)
    }

    @Test fun lateQuotaResultCannotReviveRevokedProfileAndStopPreventsRequest() = runBlocking {
        val r = DynamicProviderRegistry(Records())
        val p = qualified(r, true)
        DynamicProviderQuotaMonitor.refresh(r, { true }, { true }, 100) { _, _ -> error("Stop must block") }
        assertNull(r.get(p.id)!!.health.quotaRemaining)
        DynamicProviderQuotaMonitor.refresh(r, { true }, { false }, 200) { _, _ ->
            r.setEnabled(p.id, false)
            FreeQuotaEvidence.Counter(50, 10)
        }
        assertFalse(r.get(p.id)!!.enabled)
        assertNull(r.get(p.id)!!.health.quotaRemaining)
    }

    @Test fun aFailedQuotaMetadataEnvelopeCannotReviveADailyBlockedProvider() = runBlocking {
        val r = DynamicProviderRegistry(Records())
        val p = qualified(r, true)
        r.observe(p) { it.failed(100, daily = true) }
        val malformed = """{"success":false,"error":{},"data":{"free_model_daily_requests":{"limit":50,"remaining":10}}}"""
        DynamicProviderQuotaMonitor.refresh(r, { true }, { false }, 200) {
            _, _ -> FreeQuotaEvidence.openRouterCounter(malformed) }
        assertTrue(r.get(p.id)!!.health.dailyQuotaBlocked)
        assertEquals(0, r.get(p.id)!!.health.quotaRemaining)
        val good = """{"data":{"free_model_daily_requests":{"limit":50,"remaining":10}}}"""
        DynamicProviderQuotaMonitor.refresh(r, { true }, { false }, 201) {
            _, _ -> FreeQuotaEvidence.openRouterCounter(good) }
        assertFalse(r.get(p.id)!!.health.dailyQuotaBlocked)
        assertEquals(10, r.get(p.id)!!.health.quotaRemaining)
    }
}
